package com.community.discussion.answer;

import com.community.discussion.support.FakeAnswerLlm;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.timelimiter.TimeLimiter;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * How the retry is counted by the circuit breaker and the time limiter (the real Resilience4j objects around a fake model):
 * every actual model call is one call, judged by its transport outcome. A reply that merely lacks a citation is a SUCCESS for
 * the breaker (the dependency worked); a retry that errors or times out is a FAILURE like any other.
 */
class AnswerRetryResilienceTest {

    private static final String UNCITED = "Cache the first page for 45 seconds.";
    private static final List<AnswerCandidate> POSTS = List.of(
            new AnswerCandidate(1, 101, "T1", "c1", "u1", Instant.EPOCH, "body 1"),
            new AnswerCandidate(2, 102, "T2", "c2", "u2", Instant.EPOCH, "body 2"));

    private final FakeAnswerLlm llm = new FakeAnswerLlm();
    /** A small window so a few calls decide the state: 4 calls, open at 50% failures. */
    private final CircuitBreaker breaker = CircuitBreaker.of("t", CircuitBreakerConfig.custom()
            .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
            .slidingWindowSize(4).minimumNumberOfCalls(4).failureRateThreshold(50)
            .waitDurationInOpenState(Duration.ofMinutes(1)).build());
    private final TimeLimiter limiter = TimeLimiter.of("t", TimeLimiterConfig.custom().timeoutDuration(Duration.ofSeconds(2)).cancelRunningFuture(true).build());
    private final ResilientAnswerLlm resilient = new ResilientAnswerLlm(llm, breaker, limiter);

    private AnswerGenerator generator(Duration timeout) {
        return new AnswerGenerator(new AnswerProperties(true, 6, 1200, Duration.ofMinutes(10), timeout, false, List.of(),
                new AnswerProperties.RateLimit(10), new AnswerProperties.Breaker(10, 5, 50, Duration.ofSeconds(30)),
                new AnswerProperties.Llm("", "https://example.invalid", "m", "")), new SimpleMeterRegistry());
    }

    private AnswerGenerator.Result generate() {
        return generator(Duration.ofSeconds(8)).generate("q", POSTS, resilient);
    }

    @Test
    void anUncitedPairIsTwoSuccessfulCallsAndNeverAFailureForTheBreaker() {
        llm.replySequence(UNCITED); // uncited every time
        AnswerGenerator.Result result = generate();

        assertThat(result.response().status()).isEqualTo(AnswerStatus.NO_ANSWER);
        assertThat(llm.callCount()).isEqualTo(2);
        assertThat(breaker.getMetrics().getNumberOfSuccessfulCalls()).as("the first call and the retry").isEqualTo(2);
        assertThat(breaker.getMetrics().getNumberOfFailedCalls()).isZero();
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void manyUncitedPairsNeverOpenTheBreaker() {
        llm.replySequence(UNCITED);
        for (int i = 0; i < 6; i++) {
            assertThat(generate().response().status()).isEqualTo(AnswerStatus.NO_ANSWER);
        }
        assertThat(llm.callCount()).as("two calls per request, six requests").isEqualTo(12);
        assertThat(breaker.getMetrics().getNumberOfFailedCalls()).isZero();
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void aRetryThatTimesOutIsAFailureForTheSameBreaker() {
        llm.replyWith((system, user) -> {
            if (user.contains(AnswerPrompt.RETRY_INSTRUCTION)) {
                sleep(5_000);
            }
            return UNCITED;
        });
        // a 1.5 s budget: the first call is instant, so the retry gets about 1.5 s and is cut off by the time limiter
        AnswerGenerator.Result result = generator(Duration.ofMillis(1_500)).generate("q", POSTS, resilient);

        assertThat(result.response().status()).isEqualTo(AnswerStatus.UNAVAILABLE);
        assertThat(breaker.getMetrics().getNumberOfSuccessfulCalls()).as("the uncited first call").isEqualTo(1);
        assertThat(breaker.getMetrics().getNumberOfFailedCalls()).as("the retry that timed out").isEqualTo(1);
    }

    @Test
    void retryFailuresCountTowardsOpeningTheBreakerAndAnOpenBreakerStopsAllCalls() {
        // every request: an uncited first reply (success), then a retry that errors (failure): 50% over the 4-call window
        llm.replySequence(UNCITED, new AnswerLlm.AnswerLlmException("http 500", null),
                UNCITED, new AnswerLlm.AnswerLlmException("http 500", null));
        assertThat(generate().response().status()).isEqualTo(AnswerStatus.UNAVAILABLE);
        assertThat(generate().response().status()).isEqualTo(AnswerStatus.UNAVAILABLE);
        assertThat(llm.callCount()).isEqualTo(4);
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);

        // now the first call is refused by the open breaker: no model call, and no retry
        assertThat(generate().response().status()).isEqualTo(AnswerStatus.UNAVAILABLE);
        assertThat(llm.callCount()).as("an open breaker does not call the model").isEqualTo(4);
    }

    @Test
    void aPerCallTimeLimitIsEnforcedAndCountedByTheBreaker() {
        llm.delay(2_000).replySequence(UNCITED);
        long started = System.nanoTime();
        assertThatThrownBy(() -> resilient.complete("s", "u", Duration.ofMillis(200))).isInstanceOf(AnswerLlm.AnswerLlmException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(1_500));
        assertThat(breaker.getMetrics().getNumberOfFailedCalls()).isEqualTo(1);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
