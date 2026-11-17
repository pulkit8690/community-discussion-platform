package com.community.discussion.post;

import com.community.discussion.feed.FeedCache;
import com.community.discussion.support.AbstractVoteTest;
import com.community.discussion.support.PostCreationFailureInjector;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Soft delete of posts and comments: who may do it, what stays, what is hidden, and the never-cut rule that the
 * delete and its post.deleted outbox row commit together or not at all. Every test works in its own new community
 * (created through the API), so the cache key, the feed and the counts are its own.
 */
class SoftDeleteTest extends AbstractVoteTest {

    @Autowired
    private StringRedisTemplate redis;

    private Session alice;
    private Session bob;
    private String slug;
    private long communityId;

    @BeforeEach
    void setUp() throws Exception {
        alice = registerAndLogin();
        bob = registerAndLogin();
        slug = "sd_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        communityId = ((Number) JsonPath.read(body(postAs(alice.token(), "/api/communities",
                "{\"slug\":\"" + slug + "\",\"name\":\"Soft delete tests\"}").andExpect(status().isCreated()).andReturn()), "$.id")).longValue();
    }

    @AfterEach
    void cleanUp() {
        PostCreationFailureInjector.failNextDelete.set(false);
        String posts = "SELECT id FROM posts WHERE community_id = :c";
        jdbc.sql("DELETE FROM votes WHERE target_type = 'COMMENT' AND target_id IN (SELECT id FROM comments WHERE post_id IN (" + posts + "))").param("c", communityId).update();
        jdbc.sql("DELETE FROM votes WHERE target_type = 'POST' AND target_id IN (" + posts + ")").param("c", communityId).update();
        jdbc.sql("DELETE FROM comments WHERE parent_id IS NOT NULL AND post_id IN (" + posts + ")").param("c", communityId).update();
        jdbc.sql("DELETE FROM comments WHERE post_id IN (" + posts + ")").param("c", communityId).update();
        jdbc.sql("DELETE FROM posts WHERE community_id = :c").param("c", communityId).update();
        jdbc.sql("DELETE FROM community_members WHERE community_id = :c").param("c", communityId).update();
        jdbc.sql("DELETE FROM communities WHERE id = :c").param("c", communityId).update();
        redis.delete(FeedCache.key(communityId));
    }

    private ResultActions del(String token, String path) throws Exception {
        var request = delete(path);
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return mvc.perform(request);
    }

    private long newPost(Session author, String title, String text) throws Exception {
        return createPostIn(slug, author, title, text);
    }

    private String feedJson(String query) throws Exception {
        return body(mvc.perform(get("/api/communities/" + slug + "/feed" + query)).andExpect(status().isOk()).andReturn());
    }

    private String threadJson(long postId) throws Exception {
        return body(getPost(postId).andExpect(status().isOk()).andReturn());
    }

    // ---- authorization -------------------------------------------------------------------------

    @Test
    void onlyTheAuthorCanDeleteAPostAndRepeatingItIs204() throws Exception {
        long postId = newPost(alice, "Mine", "body");

        del(null, "/api/posts/" + postId).andExpect(status().isUnauthorized());
        del(bob.token(), "/api/posts/" + postId).andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        del(alice.token(), "/api/posts/987654321").andExpect(status().isNotFound());
        assertThat(count("SELECT COUNT(*) FROM posts WHERE id = " + postId + " AND deleted_at IS NULL")).isEqualTo(1);

        del(alice.token(), "/api/posts/" + postId).andExpect(status().isNoContent());
        del(alice.token(), "/api/posts/" + postId).andExpect(status().isNoContent()); // idempotent
        del(bob.token(), "/api/posts/" + postId).andExpect(status().isForbidden());   // still not his, deleted or not
        assertThat(count("SELECT COUNT(*) FROM outbox WHERE aggregate_id = " + postId + " AND event_type = 'post.deleted'"))
                .as("a repeated delete writes no second event").isEqualTo(1);
    }

    @Test
    void onlyTheAuthorCanDeleteACommentAndRepeatingItIs204() throws Exception {
        long postId = newPost(alice, "Thread", "body");
        long commentId = addComment(bob, postId, "bob's comment");

        del(null, "/api/comments/" + commentId).andExpect(status().isUnauthorized());
        del(alice.token(), "/api/comments/" + commentId).andExpect(status().isForbidden());
        del(bob.token(), "/api/comments/987654321").andExpect(status().isNotFound());

        del(bob.token(), "/api/comments/" + commentId).andExpect(status().isNoContent());
        del(bob.token(), "/api/comments/" + commentId).andExpect(status().isNoContent());
        del(alice.token(), "/api/comments/" + commentId).andExpect(status().isForbidden());
    }

    // ---- what a deleted item looks like --------------------------------------------------------

    @Test
    void aDeletedPostKeepsItsTitleAndCommentsButHidesItsBodyAndAuthor() throws Exception {
        String secret = "SECRET-BODY-" + UUID.randomUUID();
        long postId = newPost(alice, "Title stays", secret);
        addComment(bob, postId, "bob survives");

        String before = threadJson(postId);
        assertThat(before).contains(secret).contains(alice.username());
        assertThat((Boolean) JsonPath.read(before, "$.post.deleted")).isFalse();

        del(alice.token(), "/api/posts/" + postId).andExpect(status().isNoContent());

        String after = threadJson(postId);
        assertThat((Boolean) JsonPath.read(after, "$.post.deleted")).isTrue();
        assertThat((String) JsonPath.read(after, "$.post.title")).isEqualTo("Title stays");
        // explicit nulls, not missing fields
        assertThat(after).contains("\"body\":null").contains("\"authorId\":null").contains("\"authorName\":null");
        assertThat((Object) JsonPath.read(after, "$.post.body")).isNull();
        assertThat((Object) JsonPath.read(after, "$.post.authorId")).isNull();
        assertThat((Object) JsonPath.read(after, "$.post.authorName")).isNull();
        // the raw JSON never contains the text, the author's username, or any email
        assertThat(after).doesNotContain(secret).doesNotContain(alice.username()).doesNotContain(alice.email())
                .doesNotContain(bob.email());
        // the comments of a deleted post are still there
        assertThat((String) JsonPath.read(after, "$.comments[0].body")).isEqualTo("bob survives");
        assertThat((String) JsonPath.read(after, "$.comments[0].authorName")).isEqualTo(bob.username());
        // and the body is really gone from the database, not just hidden
        assertThat(jdbc.sql("SELECT body FROM posts WHERE id = :id").param("id", postId).query(String.class).single()).isEmpty();
    }

    @Test
    void aDeletedCommentStaysInTheTreeWithItsRepliesAndHidesItsTextAndAuthor() throws Exception {
        Session carol = registerAndLogin();
        long postId = newPost(alice, "Thread", "body");
        String secret = "BOB-SECRET-" + UUID.randomUUID();
        long commentId = addComment(bob, postId, secret);
        addReply(carol, commentId, "carol replies");

        del(bob.token(), "/api/comments/" + commentId).andExpect(status().isNoContent());

        String json = threadJson(postId);
        assertThat((Boolean) JsonPath.read(json, "$.comments[0].deleted")).isTrue();
        assertThat((Object) JsonPath.read(json, "$.comments[0].body")).isNull();
        assertThat((Object) JsonPath.read(json, "$.comments[0].authorId")).isNull();
        assertThat((Object) JsonPath.read(json, "$.comments[0].authorName")).isNull();
        assertThat(json).doesNotContain(secret).doesNotContain(bob.username()).doesNotContain(bob.email());
        // the reply under it is intact
        assertThat((String) JsonPath.read(json, "$.comments[0].replies[0].body")).isEqualTo("carol replies");
        assertThat((String) JsonPath.read(json, "$.comments[0].replies[0].authorName")).isEqualTo(carol.username());
        assertThat((Boolean) JsonPath.read(json, "$.comments[0].replies[0].deleted")).isFalse();
    }

    @Test
    void aDeletedReplyIsMaskedToo() throws Exception {
        long postId = newPost(alice, "Thread", "body");
        long commentId = addComment(alice, postId, "top");
        long replyId = addReply(bob, commentId, "REPLY-SECRET");

        del(bob.token(), "/api/comments/" + replyId).andExpect(status().isNoContent());

        String json = threadJson(postId);
        assertThat((Boolean) JsonPath.read(json, "$.comments[0].replies[0].deleted")).isTrue();
        assertThat((Object) JsonPath.read(json, "$.comments[0].replies[0].body")).isNull();
        assertThat(json).doesNotContain("REPLY-SECRET").doesNotContain(bob.username());
    }

    @Test
    void usernamesAppearInTheFeedTheThreadAndTheCreateResponsesButNeverTheEmail() throws Exception {
        String created = body(postAs(alice.token(), "/api/communities/" + slug + "/posts", postBody("Names", "body"))
                .andExpect(status().isCreated()).andReturn());
        long postId = ((Number) JsonPath.read(created, "$.id")).longValue();
        String commentResponse = body(postAs(bob.token(), "/api/posts/" + postId + "/comments", commentBody("hi"))
                .andExpect(status().isCreated()).andReturn());

        assertThat((String) JsonPath.read(created, "$.authorName")).isEqualTo(alice.username());
        assertThat((String) JsonPath.read(commentResponse, "$.authorName")).isEqualTo(bob.username());
        String feed = feedJson("?size=10");
        assertThat((String) JsonPath.read(feed, "$.items[0].authorName")).isEqualTo(alice.username());
        assertThat((Integer) JsonPath.read(feed, "$.items[0].authorId")).isEqualTo((int) alice.id()); // additive: still there
        for (String json : List.of(created, commentResponse, feed, threadJson(postId))) {
            assertThat(json).doesNotContain(alice.email()).doesNotContain(bob.email()).doesNotContainIgnoringCase("email");
        }
    }

    // ---- feed ----------------------------------------------------------------------------------

    @Test
    void theFeedExcludesDeletedPostsAndCountsOnlyLiveComments() throws Exception {
        long keep = newPost(alice, "Keep me", "body");
        long gone = newPost(alice, "Delete me", "body");
        long c1 = addComment(bob, keep, "one");
        addComment(bob, keep, "two");
        long reply = addReply(alice, c1, "reply");
        String uncachedSize = "?size=10"; // only page 0 at size 20 is cached; this reads MySQL

        assertThat(JsonPath.<List<Integer>>read(feedJson(uncachedSize), "$.items[*].id")).hasSize(2);
        assertThat(JsonPath.<List<Integer>>read(feedJson(uncachedSize), "$.items[?(@.id == " + keep + ")].commentCount").get(0)).isEqualTo(3);

        del(alice.token(), "/api/posts/" + gone).andExpect(status().isNoContent());
        del(bob.token(), "/api/comments/" + c1).andExpect(status().isNoContent());
        del(alice.token(), "/api/comments/" + reply).andExpect(status().isNoContent());

        String feed = feedJson(uncachedSize);
        assertThat(JsonPath.<List<Number>>read(feed, "$.items[*].id")).extracting(Number::longValue).containsExactly(keep);
        assertThat((Integer) JsonPath.read(feed, "$.items[0].commentCount")).as("only 'two' is still alive").isEqualTo(1);
    }

    // ---- 409s ----------------------------------------------------------------------------------

    @Test
    void commentingReplyingAndVotingOnDeletedThingsIs409() throws Exception {
        long deadPost = newPost(alice, "Dead post", "body");
        long livePost = newPost(alice, "Live post", "body");
        long deadComment = addComment(bob, livePost, "dead comment");
        long liveComment = addComment(bob, livePost, "live comment");
        long deadReply = addReply(bob, liveComment, "dead reply");
        long onDeadPost = addComment(bob, deadPost, "on the post that dies");
        del(alice.token(), "/api/posts/" + deadPost).andExpect(status().isNoContent());
        del(bob.token(), "/api/comments/" + deadComment).andExpect(status().isNoContent());
        del(bob.token(), "/api/comments/" + deadReply).andExpect(status().isNoContent());

        // comment or reply on a deleted post
        postAs(bob.token(), "/api/posts/" + deadPost + "/comments", commentBody("too late")).andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Post deleted"));
        postAs(bob.token(), "/api/comments/" + onDeadPost + "/replies", commentBody("too late")).andExpect(status().isConflict());
        // reply under a deleted comment
        postAs(alice.token(), "/api/comments/" + deadComment + "/replies", commentBody("too late")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Comment deleted"));
        // votes
        putVote(bob.token(), post(deadPost), 1).andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        putVote(bob.token(), comment(deadComment), 1).andExpect(status().isConflict());
        putVote(bob.token(), comment(deadReply), -1).andExpect(status().isConflict());
        // a LIVE comment under a deleted post is read-only too: the thread is closed
        putVote(bob.token(), comment(onDeadPost), 1).andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Post deleted"));
        // and live things still work
        postAs(bob.token(), "/api/posts/" + livePost + "/comments", commentBody("fine")).andExpect(status().isCreated());
        putVote(bob.token(), post(livePost), 1).andExpect(status().isOk());
        assertThat(rowsFor(post(deadPost))).isZero();
    }

    // ---- atomicity: never cut ------------------------------------------------------------------

    @Test
    void aFailureAfterTheSoftDeleteRollsBackTheDeleteAndItsOutboxRow() throws Exception {
        long postId = newPost(alice, "Must survive", "the body must survive too");

        PostCreationFailureInjector.failNextDelete.set(true);
        del(alice.token(), "/api/posts/" + postId).andExpect(status().isInternalServerError());
        PostCreationFailureInjector.failNextDelete.set(false);

        assertThat(count("SELECT COUNT(*) FROM posts WHERE id = " + postId + " AND deleted_at IS NULL")).as("post NOT deleted").isEqualTo(1);
        assertThat(jdbc.sql("SELECT body FROM posts WHERE id = :id").param("id", postId).query(String.class).single())
                .as("body NOT blanked").isEqualTo("the body must survive too");
        assertThat(count("SELECT COUNT(*) FROM outbox WHERE aggregate_id = " + postId + " AND event_type = 'post.deleted'"))
                .as("NO post.deleted row").isZero();
    }

    @Test
    void aSuccessfulDeleteLeavesExactlyOneUnpublishedPostDeletedRow() throws Exception {
        long postId = newPost(alice, "Goes away", "body");

        del(alice.token(), "/api/posts/" + postId).andExpect(status().isNoContent());

        var rows = jdbc.sql("SELECT event_type, published, CAST(payload AS CHAR) AS payload FROM outbox "
                + "WHERE aggregate_id = :id AND event_type = 'post.deleted'").param("id", postId).query().listOfRows();
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("published")).isEqualTo(Boolean.FALSE);
        assertThat(((Number) JsonPath.read((String) rows.get(0).get("payload"), "$.postId")).longValue()).isEqualTo(postId);
        assertThat(JsonPath.<java.util.Map<String, Object>>read((String) rows.get(0).get("payload"), "$")).containsOnlyKeys("postId");
        // the post.created row from creating it is still there, unchanged
        assertThat(count("SELECT COUNT(*) FROM outbox WHERE aggregate_id = " + postId + " AND event_type = 'post.created'")).isEqualTo(1);
    }

    // ---- cache ---------------------------------------------------------------------------------

    @Test
    void deletingAPostEvictsTheFeedKeyARolledBackDeleteDoesNotAndAVoteNeverDoes() throws Exception {
        long keep = newPost(alice, "Cached", "body");
        long victim = newPost(alice, "To delete", "body");
        String key = FeedCache.key(communityId);

        feedJson(""); // page 0, size 20: cached
        assertThat(redis.hasKey(key)).isTrue();

        putVote(bob.token(), post(keep), 1).andExpect(status().isOk());
        assertThat(redis.hasKey(key)).as("a vote must not evict").isTrue();

        PostCreationFailureInjector.failNextDelete.set(true);
        del(alice.token(), "/api/posts/" + victim).andExpect(status().isInternalServerError());
        PostCreationFailureInjector.failNextDelete.set(false);
        assertThat(redis.hasKey(key)).as("a rolled-back delete must not evict").isTrue();

        del(alice.token(), "/api/posts/" + victim).andExpect(status().isNoContent());
        assertThat(redis.hasKey(key)).as("a committed delete evicts").isFalse();
        assertThat(JsonPath.<List<Number>>read(feedJson(""), "$.items[*].id")).extracting(Number::longValue).containsExactly(keep);
    }
}
