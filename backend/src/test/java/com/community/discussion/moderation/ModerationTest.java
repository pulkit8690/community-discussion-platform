package com.community.discussion.moderation;

import com.community.discussion.feed.FeedCache;
import com.community.discussion.support.AbstractCommunityTest;
import com.community.discussion.support.PostCreationFailureInjector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpMethod;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * NEVER CUT: moderator removal. Who may remove (owner and admins only), what a removed item looks like (a [removed] shape
 * with no text, no author and no email, distinct from deleted), what it breaks (votes, comments, the feed, search), and that a
 * post removal is atomic with its post.deleted outbox row and evicts the cached page only when it commits.
 */
class ModerationTest extends AbstractCommunityTest {

    @Autowired
    private StringRedisTemplate redis;

    @AfterEach
    void putTheInjectorBack() {
        PostCreationFailureInjector.failNextRemoval.set(false);
    }

    @Test
    void onlyTheOwnerAndAdminsRemoveAndOthersNeverLearnAboutPrivatePosts() throws Exception {
        Session owner = registerAndLogin();
        Session admin = registerAndLogin();
        Session member = registerAndLogin();
        Session outsider = registerAndLogin();
        for (String visibility : new String[]{"PUBLIC", "PRIVATE"}) {
            String slug = createCommunity(owner, visibility);
            setMember(slug, admin, "ADMIN", "ACTIVE");
            setMember(slug, member, "MEMBER", "ACTIVE");
            boolean isPrivate = visibility.equals("PRIVATE");
            long byAdmin = createPostIn(slug, member, "Remove by admin", "text");
            long byOwner = createPostIn(slug, member, "Remove by owner", "text");
            long untouched = createPostIn(slug, member, "Untouched", "text");
            long comment = addComment(member, untouched, "a comment");

            for (String path : new String[]{"/api/posts/" + untouched + "/remove", "/api/comments/" + comment + "/remove"}) {
                assertThat(statusOf(HttpMethod.POST, null, path, null)).as("anonymous " + path).isEqualTo(401);
                assertThat(statusOf(HttpMethod.POST, member.token(), path, null)).as("a plain member (and the author) " + path).isEqualTo(403);
                assertThat(statusOf(HttpMethod.POST, outsider.token(), path, null)).as("an outsider " + visibility + " " + path).isEqualTo(isPrivate ? 404 : 403);
            }
            assertThat(statusOf(HttpMethod.POST, admin.token(), "/api/posts/999999999/remove", null)).isEqualTo(404);
            assertThat(statusOf(HttpMethod.POST, admin.token(), "/api/posts/" + byAdmin + "/remove", null)).as("admin").isEqualTo(204);
            assertThat(statusOf(HttpMethod.POST, owner.token(), "/api/posts/" + byOwner + "/remove", null)).as("owner").isEqualTo(204);
            assertThat(statusOf(HttpMethod.POST, owner.token(), "/api/comments/" + comment + "/remove", null)).as("owner removes a comment").isEqualTo(204);
            assertThat(statusOf(HttpMethod.POST, owner.token(), "/api/posts/" + byOwner + "/remove", null)).as("twice").isEqualTo(204);
            assertThat(count("SELECT COUNT(*) FROM posts WHERE id = " + untouched + " AND removed_at IS NULL")).isEqualTo(1);
        }
    }

    @Test
    void aRemovedItemIsShownAsRemovedWithNoTextNoAuthorAndNoEmail() throws Exception {
        Session owner = registerAndLogin();
        Session author = registerAndLogin();
        Session replier = registerAndLogin();
        String slug = createCommunity(owner, "PUBLIC");
        String secret = "secret" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        long post = createPostIn(slug, author, "Title " + secret, "Body " + secret);
        long comment = addComment(author, post, "Comment " + secret);
        addReply(replier, comment, "a live reply");

        call(HttpMethod.POST, owner.token(), "/api/comments/" + comment + "/remove", null).andExpect(status().isNoContent());
        var thread = call(HttpMethod.GET, null, "/api/posts/" + post, null)
                .andExpect(jsonPath("$.comments[0].removed").value(true)).andExpect(jsonPath("$.comments[0].deleted").value(false))
                .andExpect(jsonPath("$.comments[0].body").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.comments[0].authorName").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.comments[0].replies[0].body").value("a live reply")) // the reply stays readable
                .andReturn();
        assertThat(body(thread)).doesNotContain("Comment " + secret).doesNotContain(author.email()).doesNotContain(owner.email());

        call(HttpMethod.POST, owner.token(), "/api/posts/" + post + "/remove", null).andExpect(status().isNoContent());
        var removed = call(HttpMethod.GET, null, "/api/posts/" + post, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.post.removed").value(true)).andExpect(jsonPath("$.post.deleted").value(false))
                .andExpect(jsonPath("$.post.title").value("Title " + secret)) // the title stays, like a deleted post
                .andExpect(jsonPath("$.post.body").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.post.authorId").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.post.authorName").value(org.hamcrest.Matchers.nullValue()))
                .andReturn();
        String json = body(removed);
        assertThat(json).doesNotContain("Body " + secret).doesNotContain("Comment " + secret).doesNotContain(author.username())
                .doesNotContain(author.email()).doesNotContain(owner.email()).doesNotContain("removedBy").doesNotContain("removed_by");
        assertThat(jdbc.sql("SELECT body FROM posts WHERE id = :id").param("id", post).query(String.class).single()).as("the text is blanked in the database").isEmpty();
    }

    @Test
    void aRemovedPostLeavesTheFeedAndSearchAndClosesVotesAndComments() throws Exception {
        Session owner = registerAndLogin();
        Session author = registerAndLogin();
        Session voter = registerAndLogin();
        String slug = createCommunity(owner, "PUBLIC");
        String token = "tok" + UUID.randomUUID().toString().replace("-", "").substring(0, 14);
        long removed = createPostIn(slug, author, "Gone " + token, "body");
        long commentOnIt = addComment(voter, removed, "before the removal");
        long kept = createPostIn(slug, author, "Kept " + token, "body");
        addComment(voter, kept, "on the kept one");
        call(HttpMethod.GET, null, "/api/communities/" + slug + "/feed", null).andExpect(jsonPath("$.items.length()").value(2));

        call(HttpMethod.POST, owner.token(), "/api/posts/" + removed + "/remove", null).andExpect(status().isNoContent());

        call(HttpMethod.GET, null, "/api/communities/" + slug + "/feed", null).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(kept)).andExpect(jsonPath("$.items[0].commentCount").value(1));
        String search = body(call(HttpMethod.GET, null, "/api/search?q=" + token, null).andExpect(status().isOk()).andReturn());
        assertThat(search).contains("Kept " + token).doesNotContain("Gone " + token);
        assertThat(statusOf(HttpMethod.PUT, voter.token(), "/api/posts/" + removed + "/vote", "{\"value\":1}")).as("vote on a removed post").isEqualTo(409);
        assertThat(statusOf(HttpMethod.PUT, voter.token(), "/api/comments/" + commentOnIt + "/vote", "{\"value\":1}")).as("vote under a removed post").isEqualTo(409);
        assertThat(statusOf(HttpMethod.POST, voter.token(), "/api/posts/" + removed + "/comments", "{\"body\":\"too late\"}")).isEqualTo(409);
        assertThat(statusOf(HttpMethod.POST, voter.token(), "/api/comments/" + commentOnIt + "/replies", "{\"body\":\"too late\"}")).isEqualTo(409);
    }

    @Test
    void aRemovedCommentIsClosedToVotesAndRepliesButItsRepliesStay() throws Exception {
        Session owner = registerAndLogin();
        Session author = registerAndLogin();
        String slug = createCommunity(owner, "PUBLIC");
        long post = createPostIn(slug, author, "Title", "text");
        long comment = addComment(author, post, "to be removed");
        long reply = addReply(owner, comment, "stays");
        call(HttpMethod.POST, owner.token(), "/api/comments/" + comment + "/remove", null).andExpect(status().isNoContent());

        assertThat(statusOf(HttpMethod.PUT, author.token(), "/api/comments/" + comment + "/vote", "{\"value\":1}")).isEqualTo(409);
        assertThat(statusOf(HttpMethod.POST, author.token(), "/api/comments/" + comment + "/replies", "{\"body\":\"x\"}")).isEqualTo(409);
        assertThat(statusOf(HttpMethod.PUT, author.token(), "/api/comments/" + reply + "/vote", "{\"value\":1}")).as("the reply is live").isEqualTo(200);
    }

    @Test
    void removingAPostIsAtomicWithItsOutboxRowAndEvictsTheFeedOnlyWhenItCommits() throws Exception {
        Session owner = registerAndLogin();
        String slug = createCommunity(owner, "PUBLIC");
        long post = createPostIn(slug, owner, "Doomed", "text");
        long communityId = jdbc.sql("SELECT id FROM communities WHERE slug = :s").param("s", slug).query(Long.class).single();
        String key = FeedCache.key(communityId);
        call(HttpMethod.GET, null, "/api/communities/" + slug + "/feed", null).andExpect(status().isOk());
        assertThat(redis.hasKey(key)).isTrue();

        PostCreationFailureInjector.failNextRemoval.set(true);
        call(HttpMethod.POST, owner.token(), "/api/posts/" + post + "/remove", null).andExpect(status().isInternalServerError());
        PostCreationFailureInjector.failNextRemoval.set(false);
        assertThat(count("SELECT COUNT(*) FROM posts WHERE id = " + post + " AND removed_at IS NULL AND body = 'text'")).as("not removed").isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM outbox WHERE aggregate_id = " + post + " AND event_type = 'post.deleted'")).as("no outbox row").isZero();
        assertThat(redis.hasKey(key)).as("a rolled-back removal must not evict").isTrue();

        call(HttpMethod.POST, owner.token(), "/api/posts/" + post + "/remove", null).andExpect(status().isNoContent());
        call(HttpMethod.POST, owner.token(), "/api/posts/" + post + "/remove", null).andExpect(status().isNoContent()); // idempotent
        assertThat(count("SELECT COUNT(*) FROM outbox WHERE aggregate_id = " + post + " AND event_type = 'post.deleted'")).as("exactly one row").isEqualTo(1);
        assertThat(jdbc.sql("SELECT removed_by FROM posts WHERE id = :id").param("id", post).query(Long.class).single()).isEqualTo(owner.id());
        assertThat(redis.hasKey(key)).as("a committed removal evicts").isFalse();
    }
}
