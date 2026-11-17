package com.community.discussion.post;

import com.community.discussion.support.AbstractVoteTest;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** myVote on GET /api/posts/{id}: present for a valid token on the post, every comment and every reply. */
class MyVoteTest extends AbstractVoteTest {

    @Test
    void myVoteIsCorrectForThePostACommentAndAReplyAndAbsentWithoutAToken() throws Exception {
        Session author = registerAndLogin();
        Session alice = registerAndLogin();
        Session bob = registerAndLogin();
        long postId = createPost(author, "Votes shown back", "body");
        long commentId = addComment(author, postId, "a comment");
        long untouchedId = addComment(author, postId, "nobody votes here");
        long replyId = addReply(author, commentId, "a reply");

        vote(alice.token(), post(postId), 1);
        vote(alice.token(), comment(commentId), -1);
        vote(bob.token(), comment(replyId), 1);   // a reply is a comment row: same vote endpoint

        String asAlice = thread(postId, alice.token());
        assertThat(myVote(asAlice, "$.post")).isEqualTo(1);
        assertThat(myVote(asAlice, "$.comments[?(@.id == " + commentId + ")]")).isEqualTo(-1);
        assertThat(myVote(asAlice, "$.comments[?(@.id == " + untouchedId + ")]")).isZero();
        assertThat(myVote(asAlice, "$.comments[?(@.id == " + commentId + ")].replies[?(@.id == " + replyId + ")]")).isZero();

        String asBob = thread(postId, bob.token());
        assertThat(myVote(asBob, "$.post")).isZero();
        assertThat(myVote(asBob, "$.comments[?(@.id == " + commentId + ")]")).isZero();
        assertThat(myVote(asBob, "$.comments[?(@.id == " + commentId + ")].replies[?(@.id == " + replyId + ")]")).isEqualTo(1);

        String anonymous = body(mvc.perform(get("/api/posts/" + postId)).andExpect(status().isOk()).andReturn());
        assertThat(anonymous).as("anonymous callers get no myVote at all").doesNotContain("myVote");
        assertThat(asAlice).doesNotContain(alice.email());
    }

    @Test
    void aPostWithNoCommentsAlsoGetsMyVote() throws Exception {
        Session author = registerAndLogin();
        long postId = createPost(author, "No comments", "body");
        vote(author.token(), post(postId), -1);

        assertThat(myVote(thread(postId, author.token()), "$.post")).isEqualTo(-1);
    }

    /** A bad or expired token on this public route stays a 401 (Spring authenticates any bearer token that is sent). */
    @Test
    void aBadTokenOnThisPublicRouteIsStill401() throws Exception {
        Session author = registerAndLogin();
        long postId = createPost(author, "Public", "body");

        mvc.perform(get("/api/posts/" + postId).header("Authorization", "Bearer not-a-real-token"))
                .andExpect(status().isUnauthorized());
    }

    /** Authenticated = the anonymous queries plus exactly one (the votes query). */
    @Test
    void myVoteCostsExactlyOneExtraQuery() throws Exception {
        Session author = registerAndLogin();
        Session reader = registerAndLogin();
        long postId = createPost(author, "Query count", "body");
        for (int i = 0; i < 4; i++) {
            long c = addComment(author, postId, "comment " + i);
            addReply(author, c, "reply " + i);
        }
        vote(reader.token(), post(postId), 1);

        long a0 = selects();
        mvc.perform(get("/api/posts/" + postId)).andExpect(status().isOk());
        long anonymousSelects = selects() - a0;

        long b0 = selects();
        mvc.perform(get("/api/posts/" + postId).header("Authorization", "Bearer " + reader.token()))
                .andExpect(status().isOk());
        long authenticatedSelects = selects() - b0;

        assertThat(authenticatedSelects).as("anonymous %d selects", anonymousSelects).isEqualTo(anonymousSelects + 1);
    }

    private String thread(long postId, String token) throws Exception {
        return body(mvc.perform(get("/api/posts/" + postId).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn());
    }

    private static int myVote(String json, String path) {
        Object found = JsonPath.read(json, path.equals("$.post") ? "$.post.myVote" : path + ".myVote");
        if (found instanceof List<?> list) {
            assertThat(list).as(path).hasSize(1);
            return ((Number) list.get(0)).intValue();
        }
        return ((Number) found).intValue();
    }

    private long selects() {
        return jdbc.sql("SHOW GLOBAL STATUS LIKE 'Com_select'").query((rs, n) -> rs.getLong("Value")).single();
    }
}
