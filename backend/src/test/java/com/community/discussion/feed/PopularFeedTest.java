package com.community.discussion.feed;

import com.community.discussion.support.AbstractCommunityTest;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpMethod;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * GET /api/popular: the feed across all PUBLIC communities. Private communities (even for a member), deleted and
 * removed posts and deleted communities never appear; the same sorts and validation as a community feed; only hot page 0
 * size 20 is cached, under its own key, and the cache never serves a stale removal or a private post.
 */
class PopularFeedTest extends AbstractCommunityTest {

    @Autowired
    private StringRedisTemplate redis;

    @BeforeEach
    @AfterEach
    void clearPopularCache() {
        redis.delete(FeedCache.POPULAR_KEY);
    }

    private String popular(String token, String query) throws Exception {
        return call(HttpMethod.GET, token, "/api/popular" + query, null).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private List<Long> ids(String token, String query) throws Exception {
        return JsonPath.<List<Number>>read(popular(token, query), "$.items[*].id").stream().map(Number::longValue).toList();
    }

    @Test
    void itListsPublicPostsOnlyAndIsTheSameForEveryone() throws Exception {
        Session owner = registerAndLogin();
        Session member = registerAndLogin();
        String open = createCommunity(owner, "PUBLIC");
        String closed = createCommunity(owner, "PRIVATE");
        setMember(closed, member, "MEMBER", "ACTIVE");
        long inOpen = createPostIn(open, owner, "Public post", "text");
        long inClosed = createPostIn(closed, owner, "Private post", "text");

        for (String token : new String[]{null, member.token(), owner.token()}) {
            List<Long> ids = ids(token, "?sort=new");
            assertThat(ids).contains(inOpen).doesNotContain(inClosed);
        }
        String body = popular(null, "?sort=new");
        assertThat(JsonPath.<List<String>>read(body, "$.items[?(@.id == " + inOpen + ")].communitySlug")).containsExactly(open);
        assertThat(body).doesNotContain("\"email\"");
    }

    @Test
    void deletedAndRemovedPostsAndDeletedCommunitiesAreExcluded() throws Exception {
        Session owner = registerAndLogin();
        Session author = registerAndLogin();
        String open = createCommunity(owner, "PUBLIC");
        String doomed = createCommunity(owner, "PUBLIC");
        long live = createPostIn(open, author, "Live", "text");
        long deleted = createPostIn(open, author, "Deleted", "text");
        long removed = createPostIn(open, author, "Removed", "text");
        long inDoomed = createPostIn(doomed, author, "In a deleted community", "text");
        assertThat(ids(null, "?sort=new")).contains(live, deleted, removed, inDoomed);

        call(HttpMethod.DELETE, author.token(), "/api/posts/" + deleted, null).andExpect(status().isNoContent());
        call(HttpMethod.POST, owner.token(), "/api/posts/" + removed + "/remove", null).andExpect(status().isNoContent());
        call(HttpMethod.DELETE, owner.token(), "/api/communities/" + doomed, null).andExpect(status().isNoContent());

        assertThat(ids(null, "?sort=new")).contains(live).doesNotContain(deleted, removed, inDoomed);
    }

    @Test
    void pagesDoNotOverlapAndHasNextIsHonest() throws Exception {
        Session owner = registerAndLogin();
        String open = createCommunity(owner, "PUBLIC");
        List<Long> created = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            created.add(createPostIn(open, owner, "Post " + i, "text"));
        }
        // sort=new: the 25 newest posts overall are exactly these, newest first
        List<Long> newestFirst = new ArrayList<>(created);
        java.util.Collections.reverse(newestFirst);
        List<Long> seen = new ArrayList<>();
        for (int page = 0; page < 3; page++) {
            String body = popular(null, "?sort=new&size=10&page=" + page);
            seen.addAll(JsonPath.<List<Number>>read(body, "$.items[*].id").stream().map(Number::longValue).toList());
            if (page < 2) {
                assertThat(JsonPath.<Boolean>read(body, "$.hasNext")).as("page " + page).isTrue(); // at least 25 posts exist
            }
        }
        assertThat(seen).hasSizeBetween(25, 30).doesNotHaveDuplicates(); // exactly 25 on a clean database
        assertThat(seen.subList(0, 25)).containsExactlyElementsOf(newestFirst);
        assertThat(new HashSet<>(seen)).hasSize(seen.size());
        call(HttpMethod.GET, null, "/api/popular?size=51", null).andExpect(status().isBadRequest());
        call(HttpMethod.GET, null, "/api/popular?page=-1", null).andExpect(status().isBadRequest());
        call(HttpMethod.GET, null, "/api/popular?sort=nope", null).andExpect(status().isBadRequest());
        call(HttpMethod.GET, null, "/api/popular?t=nope", null).andExpect(status().isBadRequest());
        call(HttpMethod.GET, null, "/api/popular?sort=top&t=all", null).andExpect(status().isOk()); // t=all is the 365-day window
    }

    @Test
    void topAppliesTheWindowAcrossCommunities() throws Exception {
        Session owner = registerAndLogin();
        String a = createCommunity(owner, "PUBLIC");
        String b = createCommunity(owner, "PUBLIC");
        long inA = createPostIn(a, owner, "A", "text");
        long inB = createPostIn(b, owner, "B", "text");
        long ancient = createPostIn(a, owner, "Ancient", "text");
        jdbc.sql("UPDATE posts SET score = 5000, upvotes = 5000, created_at = UTC_TIMESTAMP(3) - INTERVAL 400 DAY WHERE id = :id").param("id", ancient).update();
        jdbc.sql("UPDATE posts SET score = 40, upvotes = 40 WHERE id = :id").param("id", inA).update();
        jdbc.sql("UPDATE posts SET score = 30, upvotes = 30 WHERE id = :id").param("id", inB).update();

        List<Long> top = ids(null, "?sort=top&t=all&size=50");
        assertThat(top).doesNotContain(ancient);
        assertThat(top.indexOf(inA)).isLessThan(top.indexOf(inB));
    }

    @Test
    void onlyHotPageZeroIsCachedAndTheCacheNeverServesAStaleRemovalOrAPrivatePost() throws Exception {
        Session owner = registerAndLogin();
        String open = createCommunity(owner, "PUBLIC");
        String closed = createCommunity(owner, "PRIVATE");
        long first = createPostIn(open, owner, "First", "text");

        popular(null, "?sort=new");
        popular(null, "?sort=hot&size=19");
        assertThat(redis.hasKey(FeedCache.POPULAR_KEY)).as("other sorts and sizes never touch the cache").isFalse();

        popular(null, ""); // hot, page 0, size 20
        assertThat(redis.hasKey(FeedCache.POPULAR_KEY)).isTrue();
        long second = createPostIn(open, owner, "Second", "text");
        assertThat(redis.hasKey(FeedCache.POPULAR_KEY)).as("a new post evicts it after commit").isFalse();
        long secret = createPostIn(closed, owner, "Secret", "text");
        for (int i = 0; i < 2; i++) { // the second round is served from the cache
            assertThat(ids(null, "")).contains(first, second).doesNotContain(secret);
        }
        call(HttpMethod.POST, owner.token(), "/api/posts/" + second + "/remove", null).andExpect(status().isNoContent());
        assertThat(ids(null, "")).contains(first).doesNotContain(second, secret);
        call(HttpMethod.GET, null, "/api/popular", null).andExpect(jsonPath("$.page").value(0)).andExpect(jsonPath("$.size").value(20));
    }
}
