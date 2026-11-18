package com.community.discussion.feed;

import com.community.discussion.support.AbstractCommunityTest;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * GET /api/feed/home: posts from the communities the caller has joined (ACTIVE, private ones included), the same sorts, windows
 * and 365-day cap as every feed, removed and deleted posts excluded, and the public feed with personalised=false for a caller who
 * has joined nothing. Needs a token.
 */
class HomeFeedTest extends AbstractCommunityTest {

    private String home(Session viewer, String query) throws Exception {
        return call(HttpMethod.GET, viewer.token(), "/api/feed/home" + query, null).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private List<Long> ids(Session viewer, String query) throws Exception {
        return JsonPath.<List<Number>>read(home(viewer, query), "$.items[*].id").stream().map(Number::longValue).toList();
    }

    @Test
    void itNeedsAToken() throws Exception {
        assertThat(statusOf(HttpMethod.GET, null, "/api/feed/home", null)).isEqualTo(401);
    }

    @Test
    void itListsOnlyTheJoinedCommunitiesAndNeverPendingOrUnjoinedOnes() throws Exception {
        Session owner = registerAndLogin();
        Session me = registerAndLogin();
        String joinedPublic = createCommunity(owner, "PUBLIC");
        String joinedPrivate = createCommunity(owner, "PRIVATE");
        String pendingPrivate = createCommunity(owner, "PRIVATE");
        String notJoined = createCommunity(owner, "PUBLIC");
        setMember(joinedPublic, me, "MEMBER", "ACTIVE");
        setMember(joinedPrivate, me, "MEMBER", "ACTIVE");
        setMember(pendingPrivate, me, "MEMBER", "PENDING");

        long a = createPostIn(joinedPublic, owner, "In a joined public community", "text");
        long b = createPostIn(joinedPrivate, owner, "In a joined private community", "text");
        long c = createPostIn(pendingPrivate, owner, "Pending: not readable", "text");
        long d = createPostIn(notJoined, owner, "Not joined", "text");

        String body = home(me, "?sort=new");
        assertThat(JsonPath.<Boolean>read(body, "$.personalised")).isTrue();
        List<Long> ids = JsonPath.<List<Number>>read(body, "$.items[*].id").stream().map(Number::longValue).toList();
        assertThat(ids).containsExactly(b, a);
        assertThat(ids).doesNotContain(c, d);
        assertThat(body).doesNotContain("\"email\"");
    }

    @Test
    void removedAndDeletedPostsAndDeletedCommunitiesAreExcluded() throws Exception {
        Session owner = registerAndLogin();
        Session me = registerAndLogin();
        String open = createCommunity(owner, "PUBLIC");
        String doomed = createCommunity(owner, "PUBLIC");
        setMember(open, me, "MEMBER", "ACTIVE");
        setMember(doomed, me, "MEMBER", "ACTIVE");
        long live = createPostIn(open, owner, "Live", "text");
        long deleted = createPostIn(open, owner, "Deleted", "text");
        long removed = createPostIn(open, owner, "Removed", "text");
        long inDoomed = createPostIn(doomed, owner, "In a deleted community", "text");
        call(HttpMethod.DELETE, owner.token(), "/api/posts/" + deleted, null).andExpect(status().isNoContent());
        call(HttpMethod.POST, owner.token(), "/api/posts/" + removed + "/remove", null).andExpect(status().isNoContent());
        call(HttpMethod.DELETE, owner.token(), "/api/communities/" + doomed, null).andExpect(status().isNoContent());

        assertThat(ids(me, "?sort=new")).containsExactly(live).doesNotContain(deleted, removed, inDoomed);
    }

    @Test
    void aViewerWithNoJoinedCommunityGetsThePublicFeedAndIsToldSo() throws Exception {
        Session owner = registerAndLogin();
        Session newcomer = registerAndLogin();
        String open = createCommunity(owner, "PUBLIC");
        String closed = createCommunity(owner, "PRIVATE");
        long pub = createPostIn(open, owner, "Public", "text");
        long secret = createPostIn(closed, owner, "Private", "text");

        String body = home(newcomer, "?sort=new");
        assertThat(JsonPath.<Boolean>read(body, "$.personalised")).isFalse();
        List<Long> ids = JsonPath.<List<Number>>read(body, "$.items[*].id").stream().map(Number::longValue).toList();
        assertThat(ids).contains(pub).doesNotContain(secret);

        // joining a (still empty) community switches to the personal feed: empty, NOT the public one
        String empty = createCommunity(owner, "PUBLIC");
        setMember(empty, newcomer, "MEMBER", "ACTIVE");
        String personal = home(newcomer, "?sort=new");
        assertThat(JsonPath.<Boolean>read(personal, "$.personalised")).isTrue();
        assertThat(JsonPath.<List<Object>>read(personal, "$.items")).isEmpty();
    }

    @Test
    void theOwnerSeesTheirOwnCommunityBecauseOwnersHaveAMembershipRow() throws Exception {
        Session owner = registerAndLogin();
        String mine = createCommunity(owner, "PRIVATE");
        long post = createPostIn(mine, owner, "Mine", "text");
        assertThat(ids(owner, "?sort=new")).containsExactly(post);
    }

    @Test
    void sortsWindowsAndTheYearCapApplyAndPagesDoNotOverlap() throws Exception {
        Session owner = registerAndLogin();
        Session me = registerAndLogin();
        String open = createCommunity(owner, "PUBLIC");
        setMember(open, me, "MEMBER", "ACTIVE");
        long low = createPostIn(open, owner, "Low", "text");
        long high = createPostIn(open, owner, "High", "text");
        long ancient = createPostIn(open, owner, "Ancient", "text");
        jdbc.sql("UPDATE posts SET score = 5, upvotes = 5 WHERE id = :id").param("id", low).update();
        jdbc.sql("UPDATE posts SET score = 50, upvotes = 50 WHERE id = :id").param("id", high).update();
        jdbc.sql("UPDATE posts SET score = 9000, upvotes = 9000, created_at = UTC_TIMESTAMP(3) - INTERVAL 400 DAY WHERE id = :id").param("id", ancient).update();

        assertThat(ids(me, "?sort=top&t=all")).containsExactly(high, low);   // capped at 365 days: the ancient post is out
        assertThat(ids(me, "?sort=hot")).containsExactly(high, low);
        assertThat(ids(me, "?sort=new")).containsExactly(high, low, ancient); // new has no window at all
    }

    @Test
    void pagesDoNotOverlap() throws Exception {
        Session owner = registerAndLogin();
        Session me = registerAndLogin();
        String open = createCommunity(owner, "PUBLIC");
        setMember(open, me, "MEMBER", "ACTIVE");
        List<Long> created = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            created.add(createPostIn(open, owner, "Post " + i, "text"));
        }
        List<Long> seen = new ArrayList<>(ids(me, "?sort=new&size=5&page=0"));
        seen.addAll(ids(me, "?sort=new&size=5&page=1"));
        seen.addAll(ids(me, "?sort=new&size=5&page=2"));
        assertThat(seen).hasSize(12).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(created);
        assertThat(JsonPath.<Boolean>read(home(me, "?sort=new&size=5&page=1"), "$.hasNext")).isTrue();
        assertThat(JsonPath.<Boolean>read(home(me, "?sort=new&size=5&page=2"), "$.hasNext")).isFalse();
        call(HttpMethod.GET, me.token(), "/api/feed/home?sort=nope", null).andExpect(status().isBadRequest());
        call(HttpMethod.GET, me.token(), "/api/feed/home?size=51", null).andExpect(status().isBadRequest());
    }
}
