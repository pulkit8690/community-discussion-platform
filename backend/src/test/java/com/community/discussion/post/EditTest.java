package com.community.discussion.post;

import com.community.discussion.feed.FeedCache;
import com.community.discussion.support.AbstractCommunityTest;
import com.community.discussion.support.PostCreationFailureInjector;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpMethod;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * NEVER CUT: editing. Author only; the title is immutable; not on deleted or removed items; edited_at and a post.updated
 * outbox row are written in ONE transaction with the new text (a rolled-back edit leaves neither), and the cached feed page is
 * evicted after a committed edit only.
 */
class EditTest extends AbstractCommunityTest {

    @Autowired
    private StringRedisTemplate redis;

    @AfterEach
    void putTheInjectorBack() {
        PostCreationFailureInjector.failNextEdit.set(false);
    }

    private String editBody(String text) {
        return "{\"body\":" + quote(text) + "}";
    }

    private int outboxRows(long postId, String type) {
        return count("SELECT COUNT(*) FROM outbox WHERE aggregate_id = " + postId + " AND event_type = '" + type + "'");
    }

    @Test
    void theAuthorEditsTheBodyTheTitleStaysAndTheThreadShowsEditedAt() throws Exception {
        Session author = registerAndLogin();
        String slug = createCommunity(author, "PUBLIC");
        long post = createPostIn(slug, author, "Original title", "first text");

        // a "title" in the request is ignored: only the body is editable
        var result = call(HttpMethod.PUT, author.token(), "/api/posts/" + post, "{\"body\":\"second text\",\"title\":\"HACKED\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Original title"))
                .andExpect(jsonPath("$.body").value("second text"))
                .andExpect(jsonPath("$.editedAt").isNotEmpty())
                .andExpect(jsonPath("$.authorName").value(author.username()))
                .andReturn();
        assertThat(body(result)).doesNotContain(author.email());
        assertThat(jdbc.sql("SELECT title FROM posts WHERE id = :id").param("id", post).query(String.class).single()).isEqualTo("Original title");

        call(HttpMethod.GET, null, "/api/posts/" + post, null).andExpect(jsonPath("$.post.body").value("second text"))
                .andExpect(jsonPath("$.post.editedAt").isNotEmpty());
        // one post.updated row, carrying the title and the NEW body (what the consumer re-embeds)
        List<Map<String, Object>> rows = jdbc.sql("SELECT payload FROM outbox WHERE aggregate_id = :id AND event_type = 'post.updated'")
                .param("id", post).query().listOfRows();
        assertThat(rows).hasSize(1);
        String payload = (String) rows.get(0).get("payload");
        assertThat((String) JsonPath.read(payload, "$.body")).isEqualTo("second text");
        assertThat((String) JsonPath.read(payload, "$.title")).isEqualTo("Original title");

        // saving the same text again changes nothing and writes nothing
        call(HttpMethod.PUT, author.token(), "/api/posts/" + post, editBody("second text")).andExpect(status().isOk());
        assertThat(outboxRows(post, "post.updated")).isEqualTo(1);
    }

    @Test
    void whoMayEditWhat() throws Exception {
        Session author = registerAndLogin();
        Session other = registerAndLogin();
        Session outsider = registerAndLogin();
        String slug = createCommunity(author, "PRIVATE");
        setMember(slug, other, "MEMBER", "ACTIVE");
        long post = createPostIn(slug, author, "Title", "text");
        long deleted = createPostIn(slug, author, "Gone", "text");
        call(HttpMethod.DELETE, author.token(), "/api/posts/" + deleted, null).andExpect(status().isNoContent());
        long removed = createPostIn(slug, author, "Removed", "text");
        call(HttpMethod.POST, author.token(), "/api/posts/" + removed + "/remove", null).andExpect(status().isNoContent());

        assertThat(statusOf(HttpMethod.PUT, null, "/api/posts/" + post, editBody("x"))).isEqualTo(401);
        assertThat(statusOf(HttpMethod.PUT, other.token(), "/api/posts/" + post, editBody("x"))).as("a member who is not the author").isEqualTo(403);
        assertThat(statusOf(HttpMethod.PUT, outsider.token(), "/api/posts/" + post, editBody("x"))).as("a non-member of the private community").isEqualTo(404);
        assertThat(statusOf(HttpMethod.PUT, author.token(), "/api/posts/999999999", editBody("x"))).isEqualTo(404);
        assertThat(statusOf(HttpMethod.PUT, author.token(), "/api/posts/" + deleted, editBody("x"))).as("deleted").isEqualTo(409);
        assertThat(statusOf(HttpMethod.PUT, author.token(), "/api/posts/" + removed, editBody("x"))).as("removed").isEqualTo(409);
        assertThat(statusOf(HttpMethod.PUT, author.token(), "/api/posts/" + post, "{\"body\":\"\"}")).isEqualTo(400);
        assertThat(statusOf(HttpMethod.PUT, author.token(), "/api/posts/" + post, "{\"body\":\"   \"}")).isEqualTo(400);
        assertThat(statusOf(HttpMethod.PUT, author.token(), "/api/posts/" + post, editBody("x".repeat(10_001)))).isEqualTo(400);
        assertThat(statusOf(HttpMethod.PUT, author.token(), "/api/posts/" + post, "{}")).isEqualTo(400);
        assertThat(jdbc.sql("SELECT body FROM posts WHERE id = :id").param("id", post).query(String.class).single()).isEqualTo("text");
    }

    @Test
    void editingAComment_authorOnly_notWhenDeletedRemovedOrUnderAGonePost() throws Exception {
        Session author = registerAndLogin();
        Session other = registerAndLogin();
        String slug = createCommunity(author, "PUBLIC");
        long post = createPostIn(slug, author, "Title", "text");
        long comment = addComment(other, post, "mine");
        long reply = addReply(author, comment, "a reply");

        call(HttpMethod.PUT, other.token(), "/api/comments/" + comment, editBody("changed")).andExpect(status().isOk())
                .andExpect(jsonPath("$.body").value("changed")).andExpect(jsonPath("$.editedAt").isNotEmpty());
        call(HttpMethod.PUT, author.token(), "/api/comments/" + reply, editBody("changed reply")).andExpect(status().isOk());
        call(HttpMethod.GET, null, "/api/posts/" + post, null).andExpect(jsonPath("$.comments[0].body").value("changed"))
                .andExpect(jsonPath("$.comments[0].editedAt").isNotEmpty())
                .andExpect(jsonPath("$.comments[0].replies[0].editedAt").isNotEmpty());

        assertThat(statusOf(HttpMethod.PUT, null, "/api/comments/" + comment, editBody("x"))).isEqualTo(401);
        assertThat(statusOf(HttpMethod.PUT, author.token(), "/api/comments/" + comment, editBody("x"))).as("someone else's comment").isEqualTo(403);
        assertThat(statusOf(HttpMethod.PUT, other.token(), "/api/comments/999999999", editBody("x"))).isEqualTo(404);
        assertThat(statusOf(HttpMethod.PUT, other.token(), "/api/comments/" + comment, "{\"body\":\"\"}")).isEqualTo(400);

        call(HttpMethod.DELETE, other.token(), "/api/comments/" + comment, null).andExpect(status().isNoContent());
        assertThat(statusOf(HttpMethod.PUT, other.token(), "/api/comments/" + comment, editBody("x"))).as("deleted").isEqualTo(409);
        call(HttpMethod.POST, author.token(), "/api/comments/" + reply + "/remove", null).andExpect(status().isNoContent());
        assertThat(statusOf(HttpMethod.PUT, author.token(), "/api/comments/" + reply, editBody("x"))).as("removed").isEqualTo(409);
    }

    /** The edit, edited_at and the outbox row commit together or not at all; only a committed edit evicts the cached page. */
    @Test
    void aRolledBackEditLeavesNeitherTheNewTextNorAnOutboxRowAndDoesNotEvictTheCache() throws Exception {
        Session author = registerAndLogin();
        String slug = createCommunity(author, "PUBLIC");
        long post = createPostIn(slug, author, "Title", "old text");
        long communityId = jdbc.sql("SELECT id FROM communities WHERE slug = :s").param("s", slug).query(Long.class).single();
        String key = FeedCache.key(communityId);
        call(HttpMethod.GET, null, "/api/communities/" + slug + "/feed", null).andExpect(status().isOk());
        assertThat(redis.hasKey(key)).isTrue();

        PostCreationFailureInjector.failNextEdit.set(true);
        call(HttpMethod.PUT, author.token(), "/api/posts/" + post, editBody("new text")).andExpect(status().isInternalServerError());
        PostCreationFailureInjector.failNextEdit.set(false);

        assertThat(jdbc.sql("SELECT body FROM posts WHERE id = :id").param("id", post).query(String.class).single()).isEqualTo("old text");
        assertThat(count("SELECT COUNT(*) FROM posts WHERE id = " + post + " AND edited_at IS NULL")).isEqualTo(1);
        assertThat(outboxRows(post, "post.updated")).isZero();
        assertThat(redis.hasKey(key)).as("a rolled-back edit must not evict").isTrue();

        call(HttpMethod.PUT, author.token(), "/api/posts/" + post, editBody("new text")).andExpect(status().isOk());
        assertThat(outboxRows(post, "post.updated")).isEqualTo(1);
        assertThat(redis.hasKey(key)).as("a committed edit evicts").isFalse();
        call(HttpMethod.GET, null, "/api/communities/" + slug + "/feed", null).andExpect(jsonPath("$.items[0].bodyPreview").value("new text"));
    }
}
