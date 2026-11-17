package com.community.discussion.comment;

import com.community.discussion.support.AbstractContentTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.time.Instant;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CommentEndpointTest extends AbstractContentTest {

    // ---- POST /api/posts/{id}/comments --------------------------------------------------------

    @Test
    void addsATopLevelCommentWithPostIdSetAndNoParent() throws Exception {
        clock.set(Instant.parse("2026-03-01T10:15:30.123Z"));
        Session author = registerAndLogin();
        long postId = createPost(author, "Post", "body");

        // the body tries to set the parent and the author; both must be ignored
        String sneaky = "{\"body\":\"first!\",\"parentId\":1,\"authorId\":999999,\"postId\":1}";
        postAs(author.token(), "/api/posts/" + postId + "/comments", sneaky)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.postId").value(postId))
                .andExpect(jsonPath("$.parentId").doesNotExist())
                .andExpect(jsonPath("$.authorId").value(author.id()))
                .andExpect(jsonPath("$.score").value(0))
                .andExpect(jsonPath("$.createdAt").value("2026-03-01T10:15:30.123Z"));

        var row = jdbc.sql("SELECT post_id, parent_id, author_id, created_at FROM comments WHERE post_id = :p")
                .param("p", postId).query().singleRow();
        assertThat(((Number) row.get("post_id")).longValue()).isEqualTo(postId);
        assertThat(row.get("parent_id")).isNull();
        assertThat(((Number) row.get("author_id")).longValue()).isEqualTo(author.id());
        assertThat(row.get("created_at")).isEqualTo(LocalDateTime.of(2026, 3, 1, 10, 15, 30, 123_000_000));
    }

    @Test
    void commentOnAMissingPostIs404() throws Exception {
        Session author = registerAndLogin();
        postAs(author.token(), "/api/posts/987654321/comments", commentBody("hello"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("Post not found."));
    }

    @Test
    void commentWithoutATokenIs401() throws Exception {
        postAs(null, "/api/posts/1/comments", commentBody("hello")).andExpect(status().isUnauthorized());
    }

    @Test
    void commentBodyMustBeNonBlankAndAtMost10000Characters() throws Exception {
        Session author = registerAndLogin();
        long postId = createPost(author, "Post", "body");
        String path = "/api/posts/" + postId + "/comments";

        postAs(author.token(), path, commentBody("x".repeat(10_000))).andExpect(status().isCreated());
        postAs(author.token(), path, commentBody("x".repeat(10_001))).andExpect(status().isBadRequest());
        postAs(author.token(), path, commentBody("  ")).andExpect(status().isBadRequest());
    }

    // ---- POST /api/comments/{id}/replies ------------------------------------------------------

    /** Never-cut invariant, part 1: a reply to a top-level comment works and stores the PARENT's post_id. */
    @Test
    void aReplyToATopLevelCommentSucceedsAndCopiesThePostIdFromTheParent() throws Exception {
        Session author = registerAndLogin();
        long postId = createPost(author, "Post", "body");
        long otherPostId = createPost(author, "Another post", "body");
        long parentId = addComment(author, postId, "top level");

        // the body tries to point the reply at another post; the parent decides
        String sneaky = "{\"body\":\"a reply\",\"postId\":" + otherPostId + ",\"authorId\":999999}";
        postAs(author.token(), "/api/comments/" + parentId + "/replies", sneaky)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.postId").value(postId))
                .andExpect(jsonPath("$.parentId").value(parentId))
                .andExpect(jsonPath("$.authorId").value(author.id()));

        var row = jdbc.sql("SELECT post_id, parent_id FROM comments WHERE parent_id = :p").param("p", parentId)
                .query().singleRow();
        assertThat(((Number) row.get("post_id")).longValue()).isEqualTo(postId);
        assertThat(((Number) row.get("parent_id")).longValue()).isEqualTo(parentId);
    }

    /** Never-cut invariant, part 2: depth is capped at two levels. A reply to a reply is a 400 and inserts nothing. */
    @Test
    void aReplyToAReplyIs400AndInsertsNoRow() throws Exception {
        Session author = registerAndLogin();
        long postId = createPost(author, "Post", "body");
        long parentId = addComment(author, postId, "top level");
        long replyId = addReply(author, parentId, "first-level reply");
        int commentsBefore = count("SELECT COUNT(*) FROM comments");

        postAs(author.token(), "/api/comments/" + replyId + "/replies", commentBody("a reply to a reply"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Replies cannot be nested"))
                .andExpect(jsonPath("$.detail").value(
                        org.hamcrest.Matchers.containsStringIgnoringCase("replies cannot be nested")));

        assertThat(count("SELECT COUNT(*) FROM comments")).isEqualTo(commentsBefore);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM comments WHERE parent_id = :id").param("id", replyId)
                .query(Integer.class).single()).isZero();
    }

    @Test
    void replyToAMissingCommentIs404() throws Exception {
        Session author = registerAndLogin();
        postAs(author.token(), "/api/comments/987654321/replies", commentBody("hello"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Comment not found."));
    }

    @Test
    void replyWithoutATokenIs401() throws Exception {
        postAs(null, "/api/comments/1/replies", commentBody("hello")).andExpect(status().isUnauthorized());
    }
}
