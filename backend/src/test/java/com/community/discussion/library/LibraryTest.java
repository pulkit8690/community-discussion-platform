package com.community.discussion.library;

import com.community.discussion.support.AbstractCommunityTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

import java.util.stream.Collectors;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** NEVER CUT where it touches access: save and hide only what you can read, the saved list and post-states leak nothing, the 50-id cap. */
class LibraryTest extends AbstractCommunityTest {

    @Test
    void saveAndHideAreIdempotentAndOnlyForWhatYouMayRead() throws Exception {
        Session owner = registerAndLogin();
        Session user = registerAndLogin();
        Session outsider = registerAndLogin();
        String open = createCommunity(owner, "PUBLIC");
        String closed = createCommunity(owner, "PRIVATE");
        setMember(closed, user, "MEMBER", "ACTIVE");
        long post = createPostIn(open, owner, "Open", "text");
        long comment = addComment(owner, post, "a comment");
        long privatePost = createPostIn(closed, owner, "Closed", "text");

        for (int i = 0; i < 2; i++) {
            assertThat(statusOf(HttpMethod.PUT, user.token(), "/api/posts/" + post + "/save", null)).isEqualTo(204);
            assertThat(statusOf(HttpMethod.PUT, user.token(), "/api/comments/" + comment + "/save", null)).isEqualTo(204);
            assertThat(statusOf(HttpMethod.PUT, user.token(), "/api/posts/" + post + "/hide", null)).isEqualTo(204);
        }
        assertThat(count("SELECT COUNT(*) FROM saved_items WHERE user_id = " + user.id())).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM hidden_posts WHERE user_id = " + user.id())).isEqualTo(1);
        for (int i = 0; i < 2; i++) {
            assertThat(statusOf(HttpMethod.DELETE, user.token(), "/api/posts/" + post + "/save", null)).isEqualTo(204);
            assertThat(statusOf(HttpMethod.DELETE, user.token(), "/api/comments/" + comment + "/save", null)).isEqualTo(204);
            assertThat(statusOf(HttpMethod.DELETE, user.token(), "/api/posts/" + post + "/hide", null)).isEqualTo(204);
        }
        assertThat(count("SELECT COUNT(*) FROM saved_items WHERE user_id = " + user.id())).isZero();

        assertThat(statusOf(HttpMethod.PUT, null, "/api/posts/" + post + "/save", null)).isEqualTo(401);
        assertThat(statusOf(HttpMethod.PUT, user.token(), "/api/posts/999999999/save", null)).isEqualTo(404);
        assertThat(statusOf(HttpMethod.PUT, outsider.token(), "/api/posts/" + privatePost + "/save", null)).as("private, not a member").isEqualTo(404);
        assertThat(statusOf(HttpMethod.PUT, outsider.token(), "/api/posts/" + privatePost + "/hide", null)).isEqualTo(404);
        assertThat(statusOf(HttpMethod.PUT, user.token(), "/api/posts/" + privatePost + "/save", null)).as("private, a member").isEqualTo(204);
    }

    @Test
    void theSavedListIsNewestFirstAndDropsWhatIsGoneOrNoLongerReadable() throws Exception {
        Session owner = registerAndLogin();
        Session user = registerAndLogin();
        String open = createCommunity(owner, "PUBLIC");
        String closed = createCommunity(owner, "PRIVATE");
        setMember(closed, user, "MEMBER", "ACTIVE");
        long first = createPostIn(open, owner, "First", "text");
        long comment = addComment(owner, first, "comment text");
        long second = createPostIn(open, owner, "Second", "text");
        long privatePost = createPostIn(closed, owner, "Private one", "text");
        long deleted = createPostIn(open, owner, "Deleted one", "text");

        for (String path : new String[]{"/api/posts/" + first + "/save", "/api/comments/" + comment + "/save", "/api/posts/" + second + "/save",
                "/api/posts/" + privatePost + "/save", "/api/posts/" + deleted + "/save"}) {
            call(HttpMethod.PUT, user.token(), path, null).andExpect(status().isNoContent());
            Thread.sleep(5); // distinct millisecond timestamps, so "newest first" is unambiguous
        }
        call(HttpMethod.GET, user.token(), "/api/me/saved", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(5)))
                .andExpect(jsonPath("$.items[0].id").value(deleted)).andExpect(jsonPath("$.items[1].id").value(privatePost))
                .andExpect(jsonPath("$.items[2].id").value(second)).andExpect(jsonPath("$.items[3].type").value("COMMENT"))
                .andExpect(jsonPath("$.items[3].postId").value(first)).andExpect(jsonPath("$.items[3].preview").value("comment text"))
                .andExpect(jsonPath("$.items[4].id").value(first)).andExpect(jsonPath("$.items[0].communitySlug").value(open))
                .andExpect(jsonPath("$.hasNext").value(false));

        call(HttpMethod.DELETE, owner.token(), "/api/posts/" + deleted, null).andExpect(status().isNoContent()); // deleted: gone from the list
        call(HttpMethod.POST, owner.token(), "/api/comments/" + comment + "/remove", null).andExpect(status().isNoContent()); // removed: gone
        removeMember(closed, user); // no longer allowed to read the private post: gone
        call(HttpMethod.GET, user.token(), "/api/me/saved", null).andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[0].id").value(second)).andExpect(jsonPath("$.items[1].id").value(first));
        call(HttpMethod.GET, user.token(), "/api/me/saved?size=1", null).andExpect(jsonPath("$.items", hasSize(1))).andExpect(jsonPath("$.hasNext").value(true));
        assertThat(statusOf(HttpMethod.GET, null, "/api/me/saved", null)).isEqualTo(401);
        assertThat(statusOf(HttpMethod.GET, user.token(), "/api/me/saved?size=51", null)).isEqualTo(400);
    }

    @Test
    void postStatesAreCorrectCappedAndLeakNothingAboutInaccessiblePosts() throws Exception {
        Session owner = registerAndLogin();
        Session user = registerAndLogin();
        String open = createCommunity(owner, "PUBLIC");
        String closed = createCommunity(owner, "PRIVATE");
        long voted = createPostIn(open, owner, "Voted", "text");
        long saved = createPostIn(open, owner, "Saved", "text");
        long hidden = createPostIn(open, owner, "Hidden", "text");
        long plain = createPostIn(open, owner, "Plain", "text");
        long privatePost = createPostIn(closed, owner, "Private", "text");
        long deleted = createPostIn(open, owner, "Deleted", "text");
        call(HttpMethod.DELETE, owner.token(), "/api/posts/" + deleted, null).andExpect(status().isNoContent());
        putVote(user.token(), post(voted), -1).andExpect(status().isOk());
        call(HttpMethod.PUT, user.token(), "/api/posts/" + saved + "/save", null);
        call(HttpMethod.PUT, user.token(), "/api/posts/" + hidden + "/hide", null);

        String ids = voted + "," + saved + "," + hidden + "," + plain + "," + privatePost + "," + deleted + ",999999999";
        var result = call(HttpMethod.GET, user.token(), "/api/me/post-states?ids=" + ids, null).andExpect(status().isOk())
                .andExpect(jsonPath("$['" + voted + "'].myVote").value(-1)).andExpect(jsonPath("$['" + voted + "'].saved").value(false))
                .andExpect(jsonPath("$['" + saved + "'].saved").value(true)).andExpect(jsonPath("$['" + saved + "'].myVote").value(0))
                .andExpect(jsonPath("$['" + hidden + "'].hidden").value(true))
                .andExpect(jsonPath("$['" + plain + "'].hidden").value(false)).andReturn();
        // the private post, the deleted one and the unknown id are not mentioned at all (no 403, no null entry)
        assertThat(body(result)).doesNotContain("\"" + privatePost + "\"").doesNotContain("\"" + deleted + "\"").doesNotContain("999999999");
        assertThat(count("SELECT COUNT(*) FROM votes WHERE user_id = " + user.id())).isEqualTo(1);

        assertThat(statusOf(HttpMethod.GET, null, "/api/me/post-states?ids=" + voted, null)).isEqualTo(401);
        assertThat(statusOf(HttpMethod.GET, user.token(), "/api/me/post-states", null)).as("no ids").isEqualTo(400);
        String fifty = LongStream.rangeClosed(1, 50).mapToObj(Long::toString).collect(Collectors.joining(","));
        String fiftyOne = fifty + ",51";
        assertThat(statusOf(HttpMethod.GET, user.token(), "/api/me/post-states?ids=" + fifty, null)).as("50 is the cap").isEqualTo(200);
        assertThat(statusOf(HttpMethod.GET, user.token(), "/api/me/post-states?ids=" + fiftyOne, null)).as("51 is too many").isEqualTo(400);
    }
}
