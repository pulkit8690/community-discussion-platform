package com.community.discussion.answer;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.timelimiter.TimeLimiter;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;

import java.time.Duration;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Puts the `answer-llm` circuit breaker and a hard time limit around a model client. A call that exceeds the limit is
 * abandoned (and cancelled) and counts as a failure; once enough calls fail the breaker opens and the model is not
 * called at all until it half-opens. Either way the caller gets an {@link AnswerLlmException}, which the service turns into
 * "UNAVAILABLE" (the search page then simply has no summary card).
 */
final class ResilientAnswerLlm implements AnswerLlm {

    private static final AtomicInteger THREADS = new AtomicInteger();

    private final AnswerLlm delegate;
    private final CircuitBreaker breaker;
    private final TimeLimiter timeLimiter;
    /** Its own small pool so the time limiter can abandon a call that hangs. */
    private final ExecutorService calls = Executors.newFixedThreadPool(4, runnable -> {
        Thread t = new Thread(runnable, "answer-llm-" + THREADS.incrementAndGet());
        t.setDaemon(true);
        return t;
    });

    ResilientAnswerLlm(AnswerLlm delegate, CircuitBreaker breaker, TimeLimiter timeLimiter) {
        this.delegate = delegate;
        this.breaker = breaker;
        this.timeLimiter = timeLimiter;
    }

    @Override
    public String complete(String systemPrompt, String userPrompt) {
        return run(timeLimiter, systemPrompt, userPrompt);
    }

    /**
     * The retry's call: the same breaker (so it is counted like any other call, by its transport outcome), but a time limit of
     * {@code timeLimit}, the part of the overall budget the first call left over.
     */
    @Override
    public String complete(String systemPrompt, String userPrompt, Duration timeLimit) {
        TimeLimiter limiter = TimeLimiter.of("answer-llm-call", TimeLimiterConfig.custom()
                .timeoutDuration(timeLimit).cancelRunningFuture(true).build());
        return run(limiter, systemPrompt, userPrompt);
    }

    private String run(TimeLimiter limiter, String systemPrompt, String userPrompt) {
        try {
            return breaker.executeCallable(() ->
                    limiter.executeFutureSupplier(() -> calls.submit(() -> delegate.complete(systemPrompt, userPrompt))));
        } catch (CallNotPermittedException e) {
            throw new AnswerLlmException("model breaker is open", e);
        } catch (AnswerLlmException e) {
            throw e;
        } catch (Exception e) {
            throw new AnswerLlmException("model call failed or timed out: " + e.getClass().getSimpleName(), e);
        }
    }

    @Override
    public String modelName() {
        return delegate.modelName();
    }
}
