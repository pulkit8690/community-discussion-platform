package com.community.discussion.feed;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;

/**
 * Cache-aside storage for ONE feed page: page 0, size 20, per community, key {@code feed:{communityId}:p1:s20}.
 * The value is the response JSON written by the Jackson 3 {@link JsonMapper} (no JDK serialization).
 *
 * <p>Redis is only a cache, so nothing here ever throws: every Redis or JSON failure is logged at WARN and the
 * caller reads MySQL. The Redis client has short command and connect timeouts (application.yml), so a dead
 * or frozen Redis costs a request about 200 ms per attempt instead of hanging it.
 */
@Component
public class FeedCache {

    static final int CACHED_PAGE = 0;
    static final int CACHED_SIZE = 20;
    static final Duration TTL = Duration.ofSeconds(45);

    private static final Logger log = LoggerFactory.getLogger(FeedCache.class);

    /** What a lookup found. {@code UNAVAILABLE} means Redis itself failed (the caller should not try to write). */
    public record Lookup(FeedResponse value, Status status) {
        public enum Status { HIT, MISS, UNAVAILABLE }

        static final Lookup MISS = new Lookup(null, Status.MISS);
        static final Lookup UNAVAILABLE = new Lookup(null, Status.UNAVAILABLE);

        static Lookup hit(FeedResponse value) {
            return new Lookup(value, Status.HIT);
        }
    }

    private final StringRedisTemplate redis;
    private final JsonMapper json;

    public FeedCache(StringRedisTemplate redis, JsonMapper json) {
        this.redis = redis;
        this.json = json;
    }

    /** Only the first page at the default size is cached; every other page or size never touches Redis. */
    public static boolean isCacheable(int page, int size) {
        return page == CACHED_PAGE && size == CACHED_SIZE;
    }

    static final String POPULAR_KEY = "feed:popular:p1:s" + CACHED_SIZE;

    public static String key(long communityId) {
        return "feed:" + communityId + ":p1:s" + CACHED_SIZE;
    }

    public Lookup get(long communityId) {
        return read(key(communityId));
    }

    public Lookup getPopular() {
        return read(POPULAR_KEY);
    }

    public void putPopular(FeedResponse response) {
        write(POPULAR_KEY, response);
    }

    private Lookup read(String key) {
        String raw;
        try {
            raw = redis.opsForValue().get(key);
        } catch (RuntimeException e) {
            log.warn("Feed cache read failed, serving from MySQL: {}", e.toString());
            return Lookup.UNAVAILABLE;
        }
        if (raw == null) {
            return Lookup.MISS;
        }
        try {
            return Lookup.hit(json.readValue(raw, FeedResponse.class));
        } catch (RuntimeException e) {
            // e.g. a value written by an older version of the response shape: treat as a miss, the next put replaces it
            log.warn("Feed cache value {} is unreadable, treating it as a miss: {}", key, e.toString());
            return Lookup.MISS;
        }
    }

    public void put(long communityId, FeedResponse response) {
        write(key(communityId), response);
    }

    private void write(String key, FeedResponse response) {
        try {
            redis.opsForValue().set(key, json.writeValueAsString(response), TTL);
        } catch (RuntimeException e) {
            log.warn("Feed cache write failed, response was served anyway: {}", e.toString());
        }
    }

    public void evict(long communityId) {
        try {
            redis.delete(java.util.List.of(key(communityId), POPULAR_KEY)); // a change to a community page may also be on the popular page
        } catch (RuntimeException e) {
            // the entry then simply lives out its 45 s TTL
            log.warn("Feed cache delete failed, the entry will expire by TTL: {}", e.toString());
        }
    }
}
