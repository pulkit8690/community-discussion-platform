package com.community.discussion.answer;

import com.community.discussion.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The 10-per-minute window against a real Redis, its in-memory fallback, and the controller's 429. */
class AnswerRateLimiterTest extends AbstractIntegrationTest {

    @Autowired
    private StringRedisTemplate redis;

    private static AnswerProperties props(int perMinute) {
        return new AnswerProperties(true, 6, 1200, Duration.ofMinutes(10), Duration.ofSeconds(8), false, List.of(),
                new AnswerProperties.RateLimit(perMinute), new AnswerProperties.Breaker(10, 5, 50, Duration.ofSeconds(30)),
                new AnswerProperties.Llm("", "https://example.invalid", "", ""));
    }

    private static String key() {
        return "ip:test-" + UUID.randomUUID();
    }

    @Test
    void theTenthRequestInAMinuteIsAllowedAndTheEleventhIsNot() {
        clock.set(Instant.parse("2026-11-18T10:00:10Z"));
        AnswerRateLimiter limiter = new AnswerRateLimiter(redis, props(10), clock);
        String key = key();
        for (int i = 1; i <= 10; i++) {
            assertThat(limiter.tryAcquire(key).allowed()).as("request " + i).isTrue();
        }
        AnswerRateLimiter.Decision eleventh = limiter.tryAcquire(key);
        assertThat(eleventh.allowed()).isFalse();
        assertThat(eleventh.retryAfterSeconds()).isEqualTo(50); // 10 s into the minute
    }

    @Test
    void theWindowResetsInTheNextMinute() {
        clock.set(Instant.parse("2026-11-18T10:00:59Z"));
        AnswerRateLimiter limiter = new AnswerRateLimiter(redis, props(2), clock);
        String key = key();
        assertThat(limiter.tryAcquire(key).allowed()).isTrue();
        assertThat(limiter.tryAcquire(key).allowed()).isTrue();
        assertThat(limiter.tryAcquire(key)).isEqualTo(new AnswerRateLimiter.Decision(false, 1));
        clock.advance(Duration.ofSeconds(2));
        assertThat(limiter.tryAcquire(key).allowed()).isTrue();
    }

    @Test
    void keysAreIndependent_aUserAndAnIpAndTwoUsers() {
        clock.set(Instant.parse("2026-11-18T10:00:10Z"));
        AnswerRateLimiter limiter = new AnswerRateLimiter(redis, props(1), clock);
        String ip = key(), userA = "user:" + UUID.randomUUID(), userB = "user:" + UUID.randomUUID();
        assertThat(limiter.tryAcquire(ip).allowed()).isTrue();
        assertThat(limiter.tryAcquire(ip).allowed()).isFalse();
        assertThat(limiter.tryAcquire(userA).allowed()).isTrue();
        assertThat(limiter.tryAcquire(userB).allowed()).isTrue();
        assertThat(limiter.tryAcquire(userA).allowed()).isFalse();
    }

    @Test
    void whenRedisFailsTheSameLimitHoldsInMemory() {
        clock.set(Instant.parse("2026-11-18T10:00:10Z"));
        StringRedisTemplate broken = mock(StringRedisTemplate.class);
        when(broken.opsForValue()).thenThrow(new IllegalStateException("redis down"));
        AnswerRateLimiter limiter = new AnswerRateLimiter(broken, props(3), clock);
        String key = key();
        for (int i = 0; i < 3; i++) {
            assertThat(limiter.tryAcquire(key).allowed()).isTrue();
        }
        assertThat(limiter.tryAcquire(key).allowed()).as("no outage turns into no limit").isFalse();
        clock.advance(Duration.ofSeconds(60));
        assertThat(limiter.tryAcquire(key).allowed()).isTrue();
    }
}
