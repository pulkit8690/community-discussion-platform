package com.community.discussion.feed;

import com.community.discussion.support.AbstractContentTest;
import com.community.discussion.support.PostCreationFailureInjector;
import com.community.discussion.support.RedisFreezer;
import com.jayway.jsonpath.JsonPath;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The feed cache invariants, against a real Redis 7.4 (Testcontainers). */
class FeedCacheTest extends AbstractContentTest {

    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private MeterRegistry meters;
    @Autowired
    @Qualifier("redis")
    private GenericContainer<?> redisContainer;

    private Session author;
    private String slug;
    private long communityId;
    private String key;

    @BeforeEach
    void setUp() throws Exception {
        author = registerAndLogin();
        slug = "cache-" + UUID.randomUUID().toString().substring(0, 12);
        jdbc.sql("INSERT INTO communities (slug, name, created_at) VALUES (:s, :s, UTC_TIMESTAMP(3))")
                .param("s", slug).update();
        communityId = jdbc.sql("SELECT id FROM communities WHERE slug = :s").param("s", slug).query(Long.class).single();
        key = FeedCache.key(communityId);
    }

    /** The shared database must keep exactly the seeded communities for other tests, so remove what this test made. */
    @AfterEach
    void cleanUp() {
        PostCreationFailureInjector.failNext.set(false);
        String posts = "SELECT id FROM posts WHERE community_id = :c";
        jdbc.sql("DELETE FROM votes WHERE target_type = 'POST' AND target_id IN (" + posts + ")").param("c", communityId).update();
        jdbc.sql("DELETE FROM posts WHERE community_id = :c").param("c", communityId).update();
        jdbc.sql("DELETE FROM communities WHERE id = :c").param("c", communityId).update();
        redis.delete(key);
    }

    // ---- hit / miss, TTL, key shape ----------------------------------------------------------

    @Test
    void theSecondIdenticalRequestIsACacheHitAndTheKeyHasATtlOfAtMost45Seconds() throws Exception {
        createPostIn(slug, author, "Cached post", "body");
        double hits = hits();
        double misses = misses();

        String first = feed(slug, "");
        assertThat(misses()).as("first request is a miss").isEqualTo(misses + 1);
        assertThat(hits()).isEqualTo(hits);
        assertThat(redis.hasKey(key)).isTrue();
        Long ttl = redis.getExpire(key, TimeUnit.SECONDS);
        assertThat(ttl).isBetween(1L, 45L);

        String second = feed(slug, "");
        assertThat(hits()).as("second request is a hit").isEqualTo(hits + 1);
        assertThat(misses()).isEqualTo(misses + 1);
        assertThat(second).isEqualTo(first);

        // the stored value is plain JSON (not JDK serialization) that carries the feed
        String stored = redis.opsForValue().get(key);
        assertThat((List<?>) JsonPath.read(stored, "$.items")).hasSize(1);
        assertThat((String) JsonPath.read(stored, "$.items[0].title")).isEqualTo("Cached post");
        assertThat(key).isEqualTo("feed:" + communityId + ":p1:s20");
    }

    @Test
    void onlyPageZeroAtSize20IsCachedEverythingElseSkipsRedis() throws Exception {
        createPostIn(slug, author, "Not cached", "body");
        double hits = hits();
        double misses = misses();

        feed(slug, "?page=1&size=20");
        feed(slug, "?page=0&size=10");
        feed(slug, "?page=0&size=50");
        feed(slug, "?page=2&size=5");

        assertThat(redis.keys("feed:" + communityId + ":*")).isEmpty();
        assertThat(hits()).as("uncacheable requests are not counted as hits").isEqualTo(hits);
        assertThat(misses()).as("nor as misses: they never reach the cache").isEqualTo(misses);

        feed(slug, "?page=0&size=20"); // the explicit form of the default is the cached page
        assertThat(redis.hasKey(key)).isTrue();
    }

    // ---- invalidation ------------------------------------------------------------------------

    @Test
    void creatingAPostDeletesTheKeyAndTheNextFeedShowsIt() throws Exception {
        createPostIn(slug, author, "First", "body");
        feed(slug, "");
        assertThat(redis.hasKey(key)).isTrue();

        createPostIn(slug, author, "Second", "body");

        assertThat(redis.hasKey(key)).as("deleted after the commit").isFalse();
        String json = feed(slug, "");
        assertThat((List<?>) JsonPath.read(json, "$.items")).hasSize(2);
        assertThat(redis.hasKey(key)).isTrue();
    }

    @Test
    void aRolledBackPostDoesNotEvictTheKey() throws Exception {
        createPostIn(slug, author, "Stays cached", "body");
        feed(slug, "");
        assertThat(redis.hasKey(key)).isTrue();
        String before = redis.opsForValue().get(key);

        PostCreationFailureInjector.failNext.set(true);
        postAs(author.token(), "/api/communities/" + slug + "/posts", postBody("Rolled back", "body"))
                .andExpect(status().isInternalServerError());
        PostCreationFailureInjector.failNext.set(false);

        assertThat(redis.hasKey(key)).as("a rollback must not evict").isTrue();
        assertThat(redis.opsForValue().get(key)).isEqualTo(before);
        assertThat(count("SELECT COUNT(*) FROM posts WHERE title = 'Rolled back'")).isZero();
    }

    /** ADR-2: a vote never evicts. The cached page keeps its old score until the TTL or a new post. */
    @Test
    void aVoteDoesNotDeleteTheKey() throws Exception {
        long postId = createPostIn(slug, author, "Voted on", "body");
        Session voter = registerAndLogin();
        feed(slug, "");
        assertThat(redis.hasKey(key)).isTrue();

        putVote(voter.token(), postId, 1);

        assertThat(redis.hasKey(key)).as("votes must not evict").isTrue();
        double hits = hits();
        String cached = feed(slug, "");
        assertThat(hits()).isEqualTo(hits + 1);
        assertThat((Integer) JsonPath.read(cached, "$.items[0].score")).as("stale by design, up to the TTL").isZero();
        assertThat(count("SELECT score FROM posts WHERE id = " + postId)).isEqualTo(1);
    }

    // ---- Redis failure never fails a request -------------------------------------------------

    @Test
    void whenRedisIsFrozenTheFeedStill200sQuicklyAndVotesAndPostsStillSucceed() throws Exception {
        long postId = createPostIn(slug, author, "Survives a dead cache", "body");
        Session voter = registerAndLogin();
        feed(slug, ""); // connects Lettuce and primes the key
        assertThat(redis.hasKey(key)).isTrue();

        RedisFreezer freezer = new RedisFreezer(redisContainer);
        freezer.freeze();
        try {
            long t0 = System.nanoTime();
            String json = feed(slug, "");
            long feedMs = (System.nanoTime() - t0) / 1_000_000;
            assertThat((List<?>) JsonPath.read(json, "$.items")).hasSize(1);

            t0 = System.nanoTime();
            putVote(voter.token(), postId, 1);
            long voteMs = (System.nanoTime() - t0) / 1_000_000;

            t0 = System.nanoTime();
            createPostIn(slug, author, "Created while Redis is frozen", "body"); // AFTER_COMMIT delete times out, is swallowed
            long createMs = (System.nanoTime() - t0) / 1_000_000;

            System.out.printf("REDIS-FROZEN timings: feed %d ms, vote %d ms, create post %d ms%n", feedMs, voteMs, createMs);
            assertThat(feedMs).as("feed with a frozen Redis").isLessThan(1000);
            assertThat(voteMs).as("vote does not touch Redis").isLessThan(1000);
            assertThat(createMs).as("post create pays at most one cache-delete timeout").isLessThan(1500);
        } finally {
            freezer.thaw();
        }

        // after the thaw the cache works again (the Lettuce connection recovers on its own)
        boolean recovered = false;
        for (int i = 0; i < 20 && !recovered; i++) {
            feed(slug, "");
            recovered = redis.hasKey(key);
            if (!recovered) {
                Thread.sleep(250);
            }
        }
        assertThat(recovered).as("cache usable again after Redis thaws").isTrue();
    }

    // ---- helpers ------------------------------------------------------------------------------

    private String feed(String communitySlug, String query) throws Exception {
        return body(mvc.perform(get("/api/communities/" + communitySlug + "/feed" + query))
                .andExpect(status().isOk()).andReturn());
    }

    private void putVote(String token, long postId, int value) throws Exception {
        mvc.perform(put("/api/posts/" + postId + "/vote").header("Authorization", "Bearer " + token)
                        .contentType("application/json").content("{\"value\":" + value + "}"))
                .andExpect(status().isOk());
    }

    private double hits() {
        return meters.counter("feed_cache_hit").count();
    }

    private double misses() {
        return meters.counter("feed_cache_miss").count();
    }
}
