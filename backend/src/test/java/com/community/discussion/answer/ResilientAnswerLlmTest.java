package com.community.discussion.answer;

import com.community.discussion.support.FakeAnswerLlm;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.timelimiter.TimeLimiter;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/** The timeout and the circuit breaker around the model, with a scripted fake underneath (no network). */
class ResilientAnswerLlmTest {

    private final FakeAnswerLlm fake = new FakeAnswerLlm();

    private ResilientAnswerLlm wrap(Duration timeout, Duration waitOpen) {
        CircuitBreaker breaker = CircuitBreaker.of("t", CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(4).minimumNumberOfCalls(4).failureRateThreshold(50)
                .waitDurationInOpenState(waitOpen).automaticTransitionFromOpenToHalfOpenEnabled(true)
                .permittedNumberOfCallsInHalfOpenState(1).build());
        TimeLimiter limiter = TimeLimiter.of("t", TimeLimiterConfig.custom().timeoutDuration(timeout).cancelRunningFuture(true).build());
        return new ResilientAnswerLlm(fake, breaker, limiter);
    }

    @Test
    void aSuccessPassesThrough() {
        fake.replyWith("fine [1]");
        ResilientAnswerLlm llm = wrap(Duration.ofSeconds(2), Duration.ofSeconds(30));
        assertThat(llm.complete("s", "u")).isEqualTo("fine [1]");
        assertThat(llm.modelName()).isEqualTo(FakeAnswerLlm.MODEL);
        assertThat(fake.lastCall().user()).isEqualTo("u");
    }

    @Test
    void aSlowModelIsAbandonedAtTheTimeout() {
        fake.delay(3_000).replyWith("too late");
        ResilientAnswerLlm llm = wrap(Duration.ofMillis(300), Duration.ofSeconds(30));
        long started = System.nanoTime();
        assertThatThrownBy(() -> llm.complete("s", "u")).isInstanceOf(AnswerLlm.AnswerLlmException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));
    }

    @Test
    void aFailureIsAnAnswerLlmException() {
        fake.failWith(new IllegalStateException("http 500"));
        assertThatThrownBy(() -> wrap(Duration.ofSeconds(2), Duration.ofSeconds(30)).complete("s", "u"))
                .isInstanceOf(AnswerLlm.AnswerLlmException.class);
    }

    @Test
    void repeatedFailuresOpenTheBreakerAndTheModelIsNotCalledAgain() {
        fake.failWith(new IllegalStateException("http 500"));
        ResilientAnswerLlm llm = wrap(Duration.ofSeconds(2), Duration.ofSeconds(30));
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> llm.complete("s", "u")).isInstanceOf(AnswerLlm.AnswerLlmException.class);
        }
        assertThat(fake.callCount()).isEqualTo(4);
        assertThatThrownBy(() -> llm.complete("s", "u")).isInstanceOf(AnswerLlm.AnswerLlmException.class)
                .hasMessageContaining("breaker is open");
        assertThat(fake.callCount()).as("the open breaker did not call the model").isEqualTo(4);
    }

    @Test
    void theBreakerHalfOpensAndRecoversOnceTheModelWorksAgain() {
        fake.failWith(new IllegalStateException("http 500"));
        ResilientAnswerLlm llm = wrap(Duration.ofSeconds(2), Duration.ofMillis(300));
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> llm.complete("s", "u")).isInstanceOf(AnswerLlm.AnswerLlmException.class);
        }
        fake.reset();
        fake.replyWith("back [1]");
        await().atMost(Duration.ofSeconds(5)).pollInterval(Duration.ofMillis(100)).ignoreExceptions().untilAsserted(() ->
                assertThat(llm.complete("s", "u")).isEqualTo("back [1]"));
    }
}
