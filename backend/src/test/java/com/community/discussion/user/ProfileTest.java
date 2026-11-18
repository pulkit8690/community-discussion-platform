package com.community.discussion.user;

import com.community.discussion.support.AbstractCommunityTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Profiles and karma: public, computed on read, and never leaking private, deleted or removed activity. */
class ProfileTest extends AbstractCommunityTest {

    private void setScore(String table, long id, int score) {
        jdbc.sql("UPDATE " + table + " SET score = :s WHERE id = :id").param("s", score).param("id", id).update();
    }

    @Test
    void karmaCountsLivePublicContentOnly() throws Exception {
        Session user = registerAndLogin();
        Session moderator = registerAndLogin();
        String open = createCommunity(moderator, "PUBLIC");
        String closed = createCommunity(moderator, "PRIVATE");
        setMember(closed, user, "MEMBER", "ACTIVE");
        String doomed = createCommunity(moderator, "PUBLIC");

        long counted = createPostIn(open, user, "Counted", "text");           setScore("posts", counted, 10);
        long deleted = createPostIn(open, user, "Deleted", "text");           setScore("posts", deleted, 100);
        long removed = createPostIn(open, user, "Removed", "text");           setScore("posts", removed, 1000);
        long inPrivate = createPostIn(closed, user, "Private", "text");       setScore("posts", inPrivate, 10_000);
        long inDoomed = createPostIn(doomed, user, "In a deleted community", "text"); setScore("posts", inDoomed, 100_000);
        long comment = addComment(user, counted, "counted comment");          setScore("comments", comment, 5);
        long deletedComment = addComment(user, counted, "deleted comment");   setScore("comments", deletedComment, 50);
        long removedComment = addComment(user, counted, "removed comment");   setScore("comments", removedComment, 500);
        long privateComment = addComment(user, inPrivate, "private comment"); setScore("comments", privateComment, 5000);

        call(HttpMethod.DELETE, user.token(), "/api/posts/" + deleted, null).andExpect(status().isNoContent());
        call(HttpMethod.POST, moderator.token(), "/api/posts/" + removed + "/remove", null).andExpect(status().isNoContent());
        call(HttpMethod.DELETE, user.token(), "/api/comments/" + deletedComment, null).andExpect(status().isNoContent());
        call(HttpMethod.POST, moderator.token(), "/api/comments/" + removedComment + "/remove", null).andExpect(status().isNoContent());
        call(HttpMethod.DELETE, moderator.token(), "/api/communities/" + doomed, null).andExpect(status().isNoContent());

        var result = call(HttpMethod.GET, null, "/api/users/" + user.username(), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value(user.username()))
                .andExpect(jsonPath("$.postKarma").value(10)).andExpect(jsonPath("$.commentKarma").value(5))
                .andExpect(jsonPath("$.totalKarma").value(15)).andExpect(jsonPath("$.createdAt").isNotEmpty()).andReturn();
        assertThat(body(result)).doesNotContain(user.email()).doesNotContain("\"email\"");
        // the same number for everybody: a private-community member does not see a different karma
        call(HttpMethod.GET, moderator.token(), "/api/users/" + user.username(), null).andExpect(jsonPath("$.totalKarma").value(15));
        assertThat(statusOf(HttpMethod.GET, null, "/api/users/no_such_user_x", null)).isEqualTo(404);
    }

    @Test
    void theListsAreNewestFirstAndFilteredForTheViewer() throws Exception {
        Session user = registerAndLogin();
        Session member = registerAndLogin();
        Session outsider = registerAndLogin();
        String open = createCommunity(user, "PUBLIC");
        String closed = createCommunity(user, "PRIVATE");
        setMember(closed, member, "MEMBER", "ACTIVE");
        long first = createPostIn(open, user, "First", "text");
        long second = createPostIn(closed, user, "Second (private)", "text");
        long third = createPostIn(open, user, "Third", "text");
        long deleted = createPostIn(open, user, "Gone", "text");
        call(HttpMethod.DELETE, user.token(), "/api/posts/" + deleted, null);
        long c1 = addComment(user, first, "comment on first");
        long c2 = addComment(user, second, "comment in private");

        String posts = "/api/users/" + user.username() + "/posts";
        call(HttpMethod.GET, null, posts, null).andExpect(status().isOk()).andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[0].id").value(third)).andExpect(jsonPath("$.items[1].id").value(first))
                .andExpect(jsonPath("$.hasNext").value(false)).andExpect(jsonPath("$.items[0].communitySlug").value(open));
        call(HttpMethod.GET, outsider.token(), posts, null).andExpect(jsonPath("$.items", hasSize(2)));
        call(HttpMethod.GET, member.token(), posts, null).andExpect(jsonPath("$.items", hasSize(3)))
                .andExpect(jsonPath("$.items[0].id").value(third)).andExpect(jsonPath("$.items[1].id").value(second));
        call(HttpMethod.GET, user.token(), posts, null).andExpect(jsonPath("$.items", hasSize(3)));

        String comments = "/api/users/" + user.username() + "/comments";
        call(HttpMethod.GET, null, comments, null).andExpect(jsonPath("$.items", hasSize(1))).andExpect(jsonPath("$.items[0].id").value(c1))
                .andExpect(jsonPath("$.items[0].postTitle").value("First"));
        call(HttpMethod.GET, member.token(), comments, null).andExpect(jsonPath("$.items", hasSize(2))).andExpect(jsonPath("$.items[0].id").value(c2));
        assertThat(statusOf(HttpMethod.GET, null, "/api/users/no_such_user_x/posts", null)).isEqualTo(404);
        assertThat(statusOf(HttpMethod.GET, null, "/api/users/no_such_user_x/comments", null)).isEqualTo(404);
        assertThat(statusOf(HttpMethod.GET, null, posts + "?page=-1", null)).isEqualTo(400);
    }

    @Test
    void thePagesHoldTwentyAndSayWhetherThereIsMore() throws Exception {
        Session user = registerAndLogin();
        String slug = createCommunity(user, "PUBLIC");
        for (int i = 0; i < 25; i++) {
            createPostIn(slug, user, "Post " + i, "text");
        }
        String posts = "/api/users/" + user.username() + "/posts";
        call(HttpMethod.GET, null, posts, null).andExpect(jsonPath("$.items", hasSize(20))).andExpect(jsonPath("$.hasNext").value(true));
        call(HttpMethod.GET, null, posts + "?page=1", null).andExpect(jsonPath("$.items", hasSize(5))).andExpect(jsonPath("$.hasNext").value(false));
    }
}
