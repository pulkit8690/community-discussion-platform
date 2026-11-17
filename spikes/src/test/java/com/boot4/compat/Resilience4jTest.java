package com.boot4.compat;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.event.CircuitBreakerOnStateTransitionEvent;
import io.github.resilience4j.timelimiter.TimeLimiter;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Resilience4j core modules - programmatic config test.
 * Verifies: automaticTransitionFromOpenToHalfOpenEnabled(true) and onStateTransition event.
 */
public class Resilience4jTest {

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();

    @Test
    void circuitBreakerFiresStateTransitionEvents() throws Exception {
        AtomicBoolean transitionFired = new AtomicBoolean(false);
        AtomicReference<CircuitBreaker.State> fromState = new AtomicReference<>();
        AtomicReference<CircuitBreaker.State> toState = new AtomicReference<>();

        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
                .slidingWindowSize(3)
                .minimumNumberOfCalls(2)
                .failureRateThreshold(50f)
                .waitDurationInOpenState(Duration.ofSeconds(1))
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                .permittedNumberOfCallsInHalfOpenState(2)
                .build();

        CircuitBreaker circuitBreaker = CircuitBreaker.of("test", config);

        circuitBreaker.getEventPublisher()
                .onStateTransition((CircuitBreakerOnStateTransitionEvent event) -> {
                    transitionFired.set(true);
                    fromState.set(event.getStateTransition().getFromState());
                    toState.set(event.getStateTransition().getToState());
                });

        // Transition CLOSED -> OPEN
        for (int i = 0; i < 3; i++) {
            try {
                circuitBreaker.executeCallable(() -> {
                    throw new RuntimeException("fail");
                });
            } catch (Exception ignored) {
            }
        }

        assertEquals(CircuitBreaker.State.OPEN, circuitBreaker.getState());
        assertTrue(fromState.get() == CircuitBreaker.State.CLOSED || fromState.get() == null,
                "Should have transitioned from CLOSED");

        // Wait for automatic transition to HALF_OPEN
        Thread.sleep(1500);

        assertEquals(CircuitBreaker.State.HALF_OPEN, circuitBreaker.getState(),
                "Should auto-transition to HALF_OPEN after waitDuration");
        assertTrue(transitionFired.get(), "State transition event should have fired");
        assertEquals(CircuitBreaker.State.HALF_OPEN, toState.get());
    }

    @AfterEach
    void shutdownScheduler() {
        scheduler.shutdownNow();
    }

    @Test
    void timeLimiterEnforcesTimeout() {
        TimeLimiterConfig config = TimeLimiterConfig.custom()
                .timeoutDuration(Duration.ofSeconds(2))
                .build();

        TimeLimiter timeLimiter = TimeLimiter.of("test", config);

        // executeCompletionStage(ScheduledExecutorService, Supplier<F extends CompletionStage<T>>)
        Supplier<CompletableFuture<String>> neverCompletes = CompletableFuture::new;

        long start = System.nanoTime();
        ExecutionException ex = assertThrows(ExecutionException.class, () ->
                timeLimiter.executeCompletionStage(scheduler, neverCompletes)
                        .toCompletableFuture()
                        .get(5, TimeUnit.SECONDS));
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertInstanceOf(TimeoutException.class, ex.getCause());
        assertTrue(elapsedMs >= 1900 && elapsedMs < 4000,
                "timeout should fire near the 2s limit, was " + elapsedMs + "ms");
    }
}