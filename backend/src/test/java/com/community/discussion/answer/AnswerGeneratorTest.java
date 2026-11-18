package com.community.discussion.answer;

import com.community.discussion.support.FakeAnswerLlm;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.timelimiter.TimeLimiter;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The single retry for a reply that said something but cited nothing, with a fake model (no network): when it happens, when
 * it must not, how many calls it costs, what it is cached as, and the time budget it shares.
 */
class AnswerGeneratorTest {

    private static final String UNCITED = "Cache the first page for 45 seconds and delete the key on a new post.";
    private static final String CITED = "Cache the first page for 45 seconds [2] and delete the key on a new post [1].";

    private final FakeAnswerLlm llm = new FakeAnswerLlm();
    private final MeterRegistry meters = new SimpleMeterRegistry();

    private static List<AnswerCandidate> posts() {
        return IntStream.rangeClosed(1, 3)
                .mapToObj(n -> new AnswerCandidate(n, 100 + n, "Title " + n, "c" + n, "user" + n, Instant.EPOCH, "body of post " + n))
                .toList();
    }

    private static AnswerProperties props(Duration timeout) {
        return new AnswerProperties(true, 6, 1200, Duration.ofMinutes(10), timeout, false, List.of(),
                new AnswerProperties.RateLimit(10), new AnswerProperties.Breaker(10, 5, 50, Duration.ofSeconds(30)),
                new AnswerProperties.Llm("", "https://example.invalid", "m", ""));
    }

    private AnswerGenerator generator() {
        return new AnswerGenerator(props(Duration.ofSeconds(8)), meters);
    }

    private AnswerGenerator.Result generate(AnswerLlm model) {
        return generator().generate("how long should I cache a feed", posts(), model);
    }

    private double retries(String result) {
        return meters.counter("answer_retry", "result", result).count();
    }

    // ---- uncited, then cited: the retry saves the answer ------------------------------------------------------

    @Test
    void uncitedThenCitedReturnsTheCitedAnswerAfterTwoCalls() {
        llm.replySequence(UNCITED, CITED);
        AnswerGenerator.Result result = generate(llm);

        assertThat(llm.callCount()).isEqualTo(2);
        assertThat(result.response().status()).isEqualTo(AnswerStatus.ANSWERED);
        // the cited answer, validated and renumbered by first appearance ([2] was cited first, so it becomes [1])
        assertThat(result.response().answer()).isEqualTo("Cache the first page for 45 seconds [1] and delete the key on a new post [2].");
        assertThat(result.response().sources()).extracting(AnswerSource::postId).containsExactly(102L, 101L);
        assertThat(result.cacheTtl()).as("a good answer keeps the normal TTL").isNull();
        assertThat(retries("answered")).isEqualTo(1);
    }

    @Test
    void theRetryIsTheSamePromptPlusTheInstructionAfterThePostsBlock() {
        llm.replySequence(UNCITED, CITED);
        generate(llm);

        FakeAnswerLlm.Call first = llm.calls().get(0);
        FakeAnswerLlm.Call second = llm.calls().get(1);
        assertThat(second.system()).isEqualTo(first.system());
        assertThat(first.user()).doesNotContain(AnswerPrompt.RETRY_INSTRUCTION);
        assertThat(second.user()).isEqualTo(first.user() + "\n\nCite every claim with [n] using the post numbers.");
        // outside the data block: after the one real closing tag, so no post text can forge or remove it
        assertThat(second.user().indexOf(AnswerPrompt.RETRY_INSTRUCTION)).isGreaterThan(second.user().lastIndexOf("</posts>"));
    }

    // ---- uncited, then uncited: NO_ANSWER, exactly two calls, a short cache ---------------------------------------

    @Test
    void uncitedThenUncitedIsNoAnswerAfterExactlyTwoCallsAndIsCachedBriefly() {
        llm.replySequence(UNCITED, UNCITED, CITED); // a third call would have been cited: it must never happen
        AnswerGenerator.Result result = generate(llm);

        assertThat(llm.callCount()).as("one retry, never two").isEqualTo(2);
        assertThat(result.response().status()).isEqualTo(AnswerStatus.NO_ANSWER);
        assertThat(result.response().answer()).isNull();
        assertThat(result.response().sources()).isEmpty();
        assertThat(result.cacheTtl()).isEqualTo(AnswerGenerator.SHORT_CACHE_TTL).isEqualTo(Duration.ofSeconds(30));
        assertThat(retries("still_uncited")).isEqualTo(1);
    }

    @Test
    void uncitedThenAGenuineRefusalIsNoAnswerCachedBrieflyToo() {
        llm.replySequence(UNCITED, "NO_ANSWER");
        AnswerGenerator.Result result = generate(llm);
        assertThat(llm.callCount()).isEqualTo(2);
        assertThat(result.response().status()).isEqualTo(AnswerStatus.NO_ANSWER);
        assertThat(result.cacheTtl()).as("the model wavered between the two replies").isEqualTo(AnswerGenerator.SHORT_CACHE_TTL);
        assertThat(retries("refused")).isEqualTo(1);
    }

    // ---- what is NOT retried -----------------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"NO_ANSWER", "  no_answer  ", "\"No_Answer.\"", "**NO_ANSWER**", "NO_ANSWER. The posts do not mention it.", "<b>NO_ANSWER</b>"})
    void aGenuineNoAnswerIsNotRetried(String reply) {
        llm.replySequence(reply, CITED);
        AnswerGenerator.Result result = generate(llm);

        assertThat(llm.callCount()).isEqualTo(1);
        assertThat(result.response().status()).isEqualTo(AnswerStatus.NO_ANSWER);
        assertThat(result.cacheTtl()).as("a real refusal keeps the normal TTL").isNull();
        assertThat(llm.timeLimits()).isEmpty();
    }

    @Test
    void aCitedFirstReplyIsNotRetried() {
        llm.replySequence(CITED, UNCITED);
        AnswerGenerator.Result result = generate(llm);
        assertThat(llm.callCount()).isEqualTo(1);
        assertThat(result.response().status()).isEqualTo(AnswerStatus.ANSWERED);
    }

    @Test
    void aFirstCallFailureIsNeverRetried() {
        llm.replySequence(new AnswerLlm.AnswerLlmException("http 500", null), CITED);
        AnswerGenerator.Result result = generate(llm);

        assertThat(llm.callCount()).isEqualTo(1);
        assertThat(result.response().status()).isEqualTo(AnswerStatus.UNAVAILABLE);
        assertThat(retries("answered") + retries("failed") + retries("still_uncited") + retries("refused") + retries("skipped_no_budget")).isZero();
    }

    @Test
    void aFirstCallTimeoutIsNeverRetried() {
        // the real time limiter around a model that is too slow: the first call times out
        CircuitBreaker breaker = CircuitBreaker.ofDefaults("t");
        TimeLimiter limiter = TimeLimiter.of("t", TimeLimiterConfig.custom().timeoutDuration(Duration.ofMillis(200)).cancelRunningFuture(true).build());
        llm.delay(2_000).replySequence(CITED);
        AnswerGenerator.Result result = generate(new ResilientAnswerLlm(llm, breaker, limiter));

        assertThat(result.response().status()).isEqualTo(AnswerStatus.UNAVAILABLE);
        assertThat(llm.callCount()).isEqualTo(1);
        assertThat(breaker.getMetrics().getNumberOfFailedCalls()).isEqualTo(1);
    }

    @Test
    void anOpenBreakerOnTheFirstCallIsNeverRetried() {
        CircuitBreaker breaker = CircuitBreaker.of("t", CircuitBreakerConfig.custom().slidingWindowSize(2).minimumNumberOfCalls(2)
                .failureRateThreshold(50).waitDurationInOpenState(Duration.ofMinutes(1)).build());
        breaker.transitionToOpenState();
        TimeLimiter limiter = TimeLimiter.of("t", TimeLimiterConfig.custom().timeoutDuration(Duration.ofSeconds(2)).build());
        llm.replySequence(CITED);
        AnswerGenerator.Result result = generate(new ResilientAnswerLlm(llm, breaker, limiter));

        assertThat(result.response().status()).isEqualTo(AnswerStatus.UNAVAILABLE);
        assertThat(llm.callCount()).isZero();
    }

    // ---- what IS retried ----------------------------------------------------------------------------------------

    @Test
    void aReplyWhoseOnlyCitationsAreInvalidCountsAsUncitedAndIsRetried() {
        llm.replySequence("Use a TTL [7] and invalidate on write [0].", CITED);
        AnswerGenerator.Result result = generate(llm);
        assertThat(llm.callCount()).isEqualTo(2);
        assertThat(result.response().status()).isEqualTo(AnswerStatus.ANSWERED);
    }

    @Test
    void aReplyThatWasOnlyMarkupOrALinkCountsAsUncitedAndIsRetried() {
        llm.replySequence("<script>alert(1)</script>", CITED);
        assertThat(generate(llm).response().status()).isEqualTo(AnswerStatus.ANSWERED);
        assertThat(llm.callCount()).isEqualTo(2);

        llm.reset();
        llm.replySequence("https://evil.example/login", CITED);
        assertThat(generate(llm).response().status()).isEqualTo(AnswerStatus.ANSWERED);
        assertThat(llm.callCount()).isEqualTo(2);
    }

    // ---- the retry call itself failing --------------------------------------------------------------------------

    @Test
    void aRetryThatFailsIsUnavailableAndNotCached() {
        llm.replySequence(UNCITED, new AnswerLlm.AnswerLlmException("http 429", null));
        AnswerGenerator.Result result = generate(llm);

        assertThat(llm.callCount()).isEqualTo(2);
        assertThat(result.response().status()).isEqualTo(AnswerStatus.UNAVAILABLE);
        assertThat(retries("failed")).isEqualTo(1);
    }

    // ---- one shared time budget -----------------------------------------------------------------------------

    @Test
    void theRetryGetsOnlyWhatIsLeftOfTheOverallTimeBudget() {
        llm.replySequence(UNCITED, CITED);
        generator().generate("q", posts(), llm);

        assertThat(llm.timeLimits()).hasSize(1);
        Duration limit = llm.timeLimits().get(0);
        assertThat(limit).isLessThanOrEqualTo(Duration.ofSeconds(8)).isGreaterThan(Duration.ofSeconds(7));
    }

    @Test
    void theFirstCallsTimeIsTakenOutOfTheRetrysBudget() {
        llm.delay(600).replySequence(UNCITED, CITED); // each call takes 0.6 s
        new AnswerGenerator(props(Duration.ofSeconds(3)), meters).generate("q", posts(), llm);

        Duration limit = llm.timeLimits().get(0);
        assertThat(limit).as("3 s budget minus the first call's 0.6 s").isLessThan(Duration.ofMillis(2_450)).isGreaterThan(Duration.ofSeconds(1));
    }

    @Test
    void withLessThanTheMinimumBudgetLeftTheRetryIsSkippedAndTheResultIsShortCached() {
        // a 900 ms budget is already under the 1 s minimum before the first call returns
        llm.replySequence(UNCITED, CITED);
        AnswerGenerator.Result result = new AnswerGenerator(props(Duration.ofMillis(900)), meters).generate("q", posts(), llm);

        assertThat(llm.callCount()).isEqualTo(1);
        assertThat(result.response().status()).isEqualTo(AnswerStatus.NO_ANSWER);
        assertThat(result.cacheTtl()).isEqualTo(AnswerGenerator.SHORT_CACHE_TTL);
        assertThat(retries("skipped_no_budget")).isEqualTo(1);
    }

    @Test
    void theRetryNeverRunsPastItsLimitEvenThroughTheRealTimeLimiter() {
        // first call instant, the retry would take 5 s: it must be cut off at the remaining budget (about 1.5 s)
        CircuitBreaker breaker = CircuitBreaker.ofDefaults("t");
        TimeLimiter limiter = TimeLimiter.of("t", TimeLimiterConfig.custom().timeoutDuration(Duration.ofSeconds(1)).build());
        llm.replyWith((system, user) -> {
            if (user.contains(AnswerPrompt.RETRY_INSTRUCTION)) {
                sleep(5_000);
                return CITED;
            }
            return UNCITED;
        });
        long started = System.nanoTime();
        AnswerGenerator.Result result = new AnswerGenerator(props(Duration.ofMillis(1_700)), meters)
                .generate("q", posts(), new ResilientAnswerLlm(llm, breaker, limiter));
        Duration took = Duration.ofNanos(System.nanoTime() - started);

        assertThat(result.response().status()).isEqualTo(AnswerStatus.UNAVAILABLE);
        assertThat(took).as("both calls together stay inside the one budget (plus a little)").isLessThan(Duration.ofMillis(3_000));
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
