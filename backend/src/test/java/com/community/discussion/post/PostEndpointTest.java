package com.community.discussion.post;

import com.community.discussion.support.AbstractContentTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PostEndpointTest extends AbstractContentTest {

    // ---- POST /api/communities/{slug}/posts ---------------------------------------------------

    @Test
    void createsAPostWithTheAuthorFromTheTokenAndUtcCreatedAt() throws Exception {
        clock.set(Instant.parse("2026-03-01T10:15:30.123Z"));
        Session author = registerAndLogin();

        // the body tries to choose the author; it must be ignored
        String sneaky = "{\"title\":\"Hello\",\"body\":\"World\",\"authorId\":999999,\"score\":500}";
        postAs(author.token(), "/api/communities/" + SLUG + "/posts", sneaky)
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.authorId").value(author.id()))
                .andExpect(jsonPath("$.title").value("Hello"))
                .andExpect(jsonPath("$.body").value("World"))
                .andExpect(jsonPath("$.score").value(0))
                .andExpect(jsonPath("$.createdAt").value("2026-03-01T10:15:30.123Z"));

        var row = jdbc.sql("SELECT author_id, score, created_at FROM posts WHERE title = 'Hello' AND author_id = :a")
                .param("a", author.id()).query().singleRow();
        assertThat(((Number) row.get("author_id")).longValue()).isEqualTo(author.id());
        assertThat(((Number) row.get("score")).intValue()).isZero();
        assertThat(row.get("created_at")).isEqualTo(LocalDateTime.of(2026, 3, 1, 10, 15, 30, 123_000_000));
    }

    @Test
    void unknownCommunityIs404() throws Exception {
        Session author = registerAndLogin();
        postAs(author.token(), "/api/communities/no-such-community/posts", postBody("t", "b"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("Community not found."));
    }

    @Test
    void creatingAPostWithoutATokenIs401() throws Exception {
        postAs(null, "/api/communities/" + SLUG + "/posts", postBody("t", "b")).andExpect(status().isUnauthorized());
    }

    @Test
    void titleAndBodyLimitsAreEnforcedAtTheirBoundaries() throws Exception {
        Session author = registerAndLogin();
        String path = "/api/communities/" + SLUG + "/posts";

        postAs(author.token(), path, postBody("t".repeat(300), "b".repeat(10_000))).andExpect(status().isCreated());

        postAs(author.token(), path, postBody("t".repeat(301), "b"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[?(@.field == 'title')]").isNotEmpty());
        postAs(author.token(), path, postBody("t", "b".repeat(10_001)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[?(@.field == 'body')]").isNotEmpty());
        postAs(author.token(), path, postBody("   ", "b"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[?(@.field == 'title')]").isNotEmpty());
        postAs(author.token(), path, postBody("t", ""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[?(@.field == 'body')]").isNotEmpty());
        postAs(author.token(), path, "{}").andExpect(status().isBadRequest());
    }

    // ---- GET /api/posts/{id} ------------------------------------------------------------------

    @Test
    void unknownPostIs404() throws Exception {
        getPost(987_654_321L)
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("Post not found."));
    }

    /** Public (no token), and the thread comes back in the documented order. */
    @Test
    void aPostPageNeedsNoTokenAndOrdersCommentsAndReplies() throws Exception {
        Session author = registerAndLogin();
        clock.set(Instant.parse("2026-03-01T10:00:00.000Z"));
        long postId = createPost(author, "Thread", "body");

        clock.set(Instant.parse("2026-03-01T10:01:00.000Z"));
        long low = addComment(author, postId, "low score, oldest");
        clock.set(Instant.parse("2026-03-01T10:02:00.000Z"));
        long highEarly = addComment(author, postId, "high score, earlier");
        clock.set(Instant.parse("2026-03-01T10:03:00.000Z"));
        long highLateA = addComment(author, postId, "high score, later, lower id");
        long highLateB = addComment(author, postId, "high score, later, same instant, higher id");
        jdbc.sql("UPDATE comments SET score = 5 WHERE id IN (:ids)").param("ids", List.of(highEarly, highLateA, highLateB)).update();

        // replies sort by the same key as the top-level comments (here: score), ties created_at then id
        clock.set(Instant.parse("2026-03-01T10:06:00.000Z"));
        long replyLate = addReply(author, highEarly, "late reply, high score");
        clock.set(Instant.parse("2026-03-01T10:05:00.000Z"));
        long replyEarlyA = addReply(author, highEarly, "early reply, lower id");
        long replyEarlyB = addReply(author, highEarly, "early reply, same instant, higher id");
        jdbc.sql("UPDATE comments SET score = 99 WHERE id = :id").param("id", replyLate).update();

        MvcResult result = getPost(postId, "top")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.post.id").value(postId))
                .andExpect(jsonPath("$.comments", hasSize(4)))
                .andReturn();
        String json = body(result);

        List<Long> topLevel = new ArrayList<>();
        for (Object id : com.jayway.jsonpath.JsonPath.<List<Object>>read(json, "$.comments[*].id")) {
            topLevel.add(((Number) id).longValue());
        }
        assertThat(topLevel).containsExactly(highEarly, highLateA, highLateB, low);

        List<Object> replyIds = com.jayway.jsonpath.JsonPath.read(json, "$.comments[0].replies[*].id");
        assertThat(replyIds.stream().map(o -> ((Number) o).longValue()).toList())
                .containsExactly(replyLate, replyEarlyA, replyEarlyB);
        assertThat(com.jayway.jsonpath.JsonPath.<List<Object>>read(json, "$.comments[1].replies")).isEmpty();
    }

    /** One post query + one comments query, however many comments and replies there are. */
    @Test
    void loadingAPostPageRunsAtMostTwoSelects() throws Exception {
        Session author = registerAndLogin();
        long postId = createPost(author, "Many comments", "body");
        for (int i = 0; i < 5; i++) {
            long c = addComment(author, postId, "comment " + i);
            addReply(author, c, "reply a " + i);
            addReply(author, c, "reply b " + i);
        }

        long before = selectCount();
        getPost(postId).andExpect(status().isOk()).andExpect(jsonPath("$.comments", hasSize(5)));
        long after = selectCount();

        assertThat(after - before).as("SELECT statements for one post page with 15 comments").isLessThanOrEqualTo(2);
    }

    /** The cap is 200 top-level comments, best first; replies are returned only for the comments that made the cut. */
    @Test
    void aPostPageReturnsAtMost200TopLevelCommentsAndTheirReplies() throws Exception {
        Session author = registerAndLogin();
        long postId = createPost(author, "Capped", "body");
        jdbc.sql("""
                        INSERT INTO comments (post_id, parent_id, author_id, body, score, created_at)
                        WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 201)
                        SELECT :postId, NULL, :author, CONCAT('c', i), i, UTC_TIMESTAMP(3) FROM n""")
                .param("postId", postId).param("author", author.id()).update();
        long worst = jdbc.sql("SELECT id FROM comments WHERE post_id = :p AND body = 'c1'").param("p", postId)
                .query(Long.class).single();
        long best = jdbc.sql("SELECT id FROM comments WHERE post_id = :p AND body = 'c201'").param("p", postId)
                .query(Long.class).single();
        addReply(author, worst, "reply to a comment past the cap");
        addReply(author, best, "reply to the best comment");

        MvcResult result = getPost(postId, "top").andExpect(status().isOk()).andExpect(jsonPath("$.comments", hasSize(200)))
                .andExpect(jsonPath("$.comments[0].body").value("c201"))
                .andExpect(jsonPath("$.comments[199].body").value("c2"))
                .andReturn();
        String json = body(result);
        assertThat(json).doesNotContain("\"c1\"").doesNotContain("reply to a comment past the cap");
        assertThat(com.jayway.jsonpath.JsonPath.<List<Object>>read(json, "$.comments[0].replies")).hasSize(1);
    }

    /** Responses carry authorId only. Scans the raw JSON of every post and comment response for the email. */
    @Test
    void noPostOrCommentResponseExposesTheAuthorsEmail() throws Exception {
        Session author = registerAndLogin();
        String email = author.email();
        List<String> raw = new ArrayList<>();

        raw.add(body(postAs(author.token(), "/api/communities/" + SLUG + "/posts", postBody("Privacy", "body"))
                .andExpect(status().isCreated()).andReturn()));
        long postId = ((Number) com.jayway.jsonpath.JsonPath.read(raw.get(0), "$.id")).longValue();
        raw.add(body(postAs(author.token(), "/api/posts/" + postId + "/comments", commentBody("a comment"))
                .andExpect(status().isCreated()).andReturn()));
        long commentId = ((Number) com.jayway.jsonpath.JsonPath.read(raw.get(1), "$.id")).longValue();
        raw.add(body(postAs(author.token(), "/api/comments/" + commentId + "/replies", commentBody("a reply"))
                .andExpect(status().isCreated()).andReturn()));
        raw.add(body(getPost(postId).andExpect(status().isOk()).andReturn()));

        String localPart = email.substring(0, email.indexOf('@'));
        for (String json : raw) {
            assertThat(json).doesNotContain(email).doesNotContain(localPart).doesNotContainIgnoringCase("email")
                    .contains("\"authorId\":" + author.id());
        }
    }

    private long selectCount() {
        return jdbc.sql("SHOW GLOBAL STATUS LIKE 'Com_select'").query((rs, n) -> rs.getLong("Value")).single();
    }
}
