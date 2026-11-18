package com.community.discussion.feed;

import com.community.discussion.support.AbstractContentTest;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The five feed sorts against hand-computed expectations with a fixed Clock: new (no window), top and controversial (the t
 * window, strict boundaries), rising (24 h, age^2), the hot default, ties by id DESC, validation, and that only the hot first page is cached.
 */
class FeedSortTest extends AbstractContentTest {

    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");

    @Autowired
    private StringRedisTemplate redis;

    private Session author;
    private String slug;
    private long communityId;

    @BeforeEach
    void setUp() throws Exception {
        clock.set(NOW);
        author = registerAndLogin();
        slug = "sort-" + UUID.randomUUID().toString().substring(0, 12);
        jdbc.sql("INSERT INTO communities (slug, name, created_at) VALUES (:s, :s, UTC_TIMESTAMP(3))").param("s", slug).update();
        communityId = jdbc.sql("SELECT id FROM communities WHERE slug = :s").param("s", slug).query(Long.class).single();
    }

    @AfterEach
    void removeWhatThisTestCreated() {
        redis.delete(FeedCache.key(communityId));
        jdbc.sql("DELETE FROM comments WHERE post_id IN (SELECT id FROM posts WHERE community_id = :c)").param("c", communityId).update();
        jdbc.sql("DELETE FROM posts WHERE community_id = :c").param("c", communityId).update();
        jdbc.sql("DELETE FROM communities WHERE id = :c").param("c", communityId).update();
    }

    private long insertPost(int up, int down, Instant createdAt) {
        jdbc.sql("INSERT INTO posts (community_id, author_id, title, body, score, upvotes, downvotes, created_at) VALUES (:c, :a, 't', 'b', :score, :up, :down, :ts)")
                .param("c", communityId).param("a", author.id()).param("score", up - down).param("up", up).param("down", down)
                .param("ts", LocalDateTime.ofInstant(createdAt, ZoneOffset.UTC)).update();
        return jdbc.sql("SELECT MAX(id) FROM posts WHERE community_id = :c").param("c", communityId).query(Long.class).single();
    }

    private static Instant ago(Duration d) {
        return NOW.minus(d);
    }

    private String feed(String query) throws Exception {
        return mvc.perform(get("/api/communities/" + slug + "/feed" + query)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private List<Long> ids(String query) throws Exception {
        return JsonPath.<List<Number>>read(feed(query), "$.items[*].id").stream().map(Number::longValue).toList();
    }

    @Test
    void newIsByCreatedAtDescendingWithNoWindowAtAll() throws Exception {
        long old = insertPost(1000, 0, ago(Duration.ofDays(200)));   // far outside every window, still reachable by "new"
        long mid = insertPost(0, 5, ago(Duration.ofDays(3)));
        long fresh = insertPost(0, 0, ago(Duration.ofMinutes(5)));
        assertThat(ids("?sort=new")).containsExactly(fresh, mid, old);
    }

    @Test
    void topIsByScoreWithinTheWindowAndTheBoundaryIsStrict() throws Exception {
        long a = insertPost(5, 0, ago(Duration.ofHours(23).plusMinutes(59)));  // inside t=day
        long b = insertPost(9, 0, ago(Duration.ofHours(24)));                  // exactly 24 h old: outside t=day, inside t=week
        long c = insertPost(7, 0, ago(Duration.ofDays(6)));
        long d = insertPost(100, 0, ago(Duration.ofDays(40)));                 // only t=year and t=all
        long e = insertPost(50, 0, ago(Duration.ofMinutes(59)));               // inside t=hour

        assertThat(ids("?sort=top")).as("default t is day").containsExactly(e, a);
        assertThat(ids("?sort=top&t=hour")).containsExactly(e);
        assertThat(ids("?sort=top&t=day")).containsExactly(e, a);
        assertThat(ids("?sort=top&t=week")).containsExactly(e, b, c, a);
        assertThat(ids("?sort=top&t=month")).containsExactly(e, b, c, a);
        assertThat(ids("?sort=top&t=year")).containsExactly(d, e, b, c, a);
        assertThat(ids("?sort=top&t=all")).containsExactly(d, e, b, c, a);
    }

    @Test
    void tAllIsCappedAtOneYear() throws Exception {
        long recent = insertPost(5, 3, ago(Duration.ofDays(364)));
        long ancient = insertPost(900, 0, ago(Duration.ofDays(400)));          // older than a year: never a candidate
        assertThat(ids("?sort=top&t=all")).containsExactly(recent);
        assertThat(ids("?sort=top&t=year")).containsExactly(recent);
        assertThat(ids("?sort=controversial&t=all")).containsExactly(recent);
        assertThat(ids("?sort=new")).as("new has no window").containsExactly(recent, ancient);
    }

    @Test
    void tiesAreBrokenByIdDescendingForEverySort() throws Exception {
        long first = insertPost(5, 0, ago(Duration.ofHours(2)));
        long second = insertPost(5, 0, ago(Duration.ofHours(2)));
        long third = insertPost(5, 0, ago(Duration.ofHours(2)));
        for (String sort : new String[]{"hot", "top", "rising", "new"}) {
            assertThat(ids("?sort=" + sort)).as(sort).containsExactly(third, second, first);
        }
        // controversial: all three are 5 up / 0 down, which is 0, so they tie as well
        assertThat(ids("?sort=controversial")).containsExactly(third, second, first);
    }

    /** rising = score / (age_hours + 2)^2 over the last 24 hours only. */
    @Test
    void risingFavoursAFreshPostGatheringVotesOverAnOlderHigherOne() throws Exception {
        long fresh = insertPost(10, 0, ago(Duration.ofHours(1)));      // 10 / 3^2   = 1.11
        long older = insertPost(30, 0, ago(Duration.ofHours(10)));     // 30 / 12^2  = 0.208
        long outside = insertPost(500, 0, ago(Duration.ofHours(25)));  // beyond 24 h: not a candidate
        long hotWinner = insertPost(40, 0, ago(Duration.ofHours(5)));  // 40 / 7^2 = 0.816

        assertThat(ids("?sort=rising")).containsExactly(fresh, hotWinner, older);
        assertThat(ids("?sort=rising")).doesNotContain(outside);
        // hot (^1.5) ranks them differently: the 25-hour-old 500-point post is still a candidate there and leads
        assertThat(ids("?sort=hot")).containsSubsequence(hotWinner, fresh);
    }

    /** controversial = 0 when either count is 0, else (up + down) ^ (min / max). */
    @Test
    void controversialPrefersManyVotesWithAnEvenSplit() throws Exception {
        long even = insertPost(50, 50, ago(Duration.ofHours(3)));      // 100 ^ 1.0  = 100
        long small = insertPost(10, 10, ago(Duration.ofHours(3)));     //  20 ^ 1.0  = 20
        long lopsided = insertPost(100, 10, ago(Duration.ofHours(3))); // 110 ^ 0.1  = 1.6
        long onlyDown = insertPost(0, 500, ago(Duration.ofHours(3)));  // 0
        long onlyUp = insertPost(300, 0, ago(Duration.ofHours(3)));    // 0
        long outsideWindow = insertPost(1000, 1000, ago(Duration.ofDays(2))); // outside t=day

        assertThat(ids("?sort=controversial")).containsExactly(even, small, lopsided, onlyUp, onlyDown);
        assertThat(ids("?sort=controversial&t=week")).startsWith(outsideWindow, even, small, lopsided);
    }

    @Test
    void deletedAndRemovedPostsAreNeverCandidatesInAnySort() throws Exception {
        long live = insertPost(1, 0, ago(Duration.ofMinutes(10)));
        long deleted = insertPost(900, 0, ago(Duration.ofMinutes(10)));
        long removed = insertPost(900, 0, ago(Duration.ofMinutes(10)));
        jdbc.sql("UPDATE posts SET deleted_at = UTC_TIMESTAMP(3), body = '' WHERE id = :id").param("id", deleted).update();
        jdbc.sql("UPDATE posts SET removed_at = UTC_TIMESTAMP(3), body = '' WHERE id = :id").param("id", removed).update();
        for (String sort : new String[]{"hot", "new", "top", "rising", "controversial"}) {
            assertThat(ids("?sort=" + sort + "&t=all")).as(sort).containsExactly(live);
        }
    }

    @Test
    void anUnknownSortOrPeriodIs400AndTheNamesAreCaseInsensitive() throws Exception {
        mvc.perform(get("/api/communities/" + slug + "/feed?sort=bogus")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/communities/" + slug + "/feed?sort=top&t=decade")).andExpect(status().isBadRequest());
        insertPost(1, 0, ago(Duration.ofMinutes(1)));
        assertThat(ids("?sort=TOP&t=ALL")).hasSize(1);
    }

    @Test
    void onlyTheHotFirstPageIsCached() throws Exception {
        insertPost(1, 0, ago(Duration.ofMinutes(1)));
        String key = FeedCache.key(communityId);
        redis.delete(key);

        for (String sort : new String[]{"new", "top", "rising", "controversial"}) {
            feed("?sort=" + sort);
            assertThat(redis.hasKey(key)).as("sort=" + sort + " must not populate the cache").isFalse();
        }
        feed("?sort=hot&page=1");
        assertThat(redis.hasKey(key)).isFalse();
        feed("");
        assertThat(redis.hasKey(key)).as("the default hot first page is cached").isTrue();
        // a different sort never reads the cached hot page back
        long newest = insertPost(1, 0, ago(Duration.ofSeconds(1)));
        assertThat(ids("?sort=new").getFirst()).isEqualTo(newest);
    }

    @Test
    void pagingWorksWithEverySort() throws Exception {
        List<Long> all = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            all.add(insertPost(i, 0, ago(Duration.ofMinutes(i + 1))));
        }
        List<Long> byNew = ids("?sort=new&size=10");
        assertThat(byNew).hasSize(10).containsExactlyElementsOf(all.subList(0, 10)); // newest first = the first inserted (1 minute old)
        assertThat(JsonPath.<Boolean>read(feed("?sort=new&size=10&page=2"), "$.hasNext")).isFalse();
        assertThat(ids("?sort=new&size=10&page=2")).hasSize(5);
        assertThat(JsonPath.<Boolean>read(feed("?sort=top&t=all&size=10"), "$.hasNext")).isTrue();
    }
}
