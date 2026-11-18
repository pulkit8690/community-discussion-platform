package com.community.discussion.answer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A fixed one-minute window per key (a user id or an IP), {@code answer.rate-limit.per-minute} requests each. The
 * counter lives in Redis (INCR + EXPIRE) so it is shared by API instances; if Redis fails the same window is kept in
 * memory instead, so the limit still holds on one instance and a Redis outage never turns into "no limit" or an error.
 */
@Component
public class AnswerRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(AnswerRateLimiter.class);
    private static final long WINDOW_SECONDS = 60;

    /** {@code retryAfterSeconds} is how long until the window resets (1 to 60); meaningful when not allowed. */
    public record Decision(boolean allowed, int retryAfterSeconds) {
    }

    private record Window(long minute, int count) {
    }

    private final StringRedisTemplate redis;
    private final AnswerProperties properties;
    private final Clock clock;
    private final ConcurrentHashMap<String, Window> local = new ConcurrentHashMap<>();

    public AnswerRateLimiter(StringRedisTemplate redis, AnswerProperties properties, Clock clock) {
        this.redis = redis;
        this.properties = properties;
        this.clock = clock;
    }

    public Decision tryAcquire(String key) {
        long nowSeconds = clock.instant().getEpochSecond();
        long minute = nowSeconds / WINDOW_SECONDS;
        int retryAfter = (int) (WINDOW_SECONDS - (nowSeconds % WINDOW_SECONDS));
        int count;
        try {
            String redisKey = "answer:rl:" + key + ":" + minute;
            Long value = redis.opsForValue().increment(redisKey);
            if (value == null) {
                throw new IllegalStateException("INCR returned null");
            }
            if (value == 1L) {
                redis.expire(redisKey, Duration.ofSeconds(WINDOW_SECONDS + 10));
            }
            count = value.intValue();
        } catch (RuntimeException e) {
            log.warn("answer rate limit: Redis failed ({}), counting in memory", e.toString());
            count = countLocally(key, minute);
        }
        return new Decision(count <= properties.rateLimit().perMinute(), retryAfter);
    }

    private int countLocally(String key, long minute) {
        if (local.size() > 10_000) {
            local.entrySet().removeIf(e -> e.getValue().minute() < minute); // old windows only
        }
        return local.merge(key, new Window(minute, 1),
                (old, fresh) -> old.minute() == minute ? new Window(minute, old.count() + 1) : fresh).count();
    }
}
