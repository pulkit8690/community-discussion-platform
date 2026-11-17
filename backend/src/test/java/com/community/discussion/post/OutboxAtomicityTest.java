package com.community.discussion.post;

import com.community.discussion.support.AbstractContentTest;
import com.community.discussion.support.PostCreationFailureInjector;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Never-cut invariant: a post and its outbox row commit together or not at all. */
class OutboxAtomicityTest extends AbstractContentTest {

    @AfterEach
    void stopInjecting() {
        PostCreationFailureInjector.failNext.set(false);
    }

    @Test
    void aSuccessfulCreateLeavesExactlyOneUnpublishedOutboxRowMatchingThePost() throws Exception {
        clock.set(Instant.parse("2026-03-01T10:15:30.123Z"));
        Session author = registerAndLogin();
        String title = "Outbox happy path " + System.nanoTime();
        String text = "Body with unicode é and a \"quote\".";

        String response = body(postAs(author.token(), "/api/communities/" + SLUG + "/posts", postBody(title, text))
                .andExpect(status().isCreated()).andReturn());
        long postId = ((Number) JsonPath.read(response, "$.id")).longValue();
        long communityId = ((Number) JsonPath.read(response, "$.communityId")).longValue();

        var rows = jdbc.sql("SELECT id, aggregate_id, event_type, published, payload, created_at FROM outbox WHERE aggregate_id = :id")
                .param("id", postId).query().listOfRows();
        assertThat(rows).hasSize(1);
        Map<String, Object> row = rows.get(0);
        assertThat(row.get("event_type")).isEqualTo("post.created");
        // Connector/J reads TINYINT(1) as a Boolean
        assertThat(row.get("published")).isEqualTo(Boolean.FALSE);
        assertThat(((LocalDateTime) row.get("created_at"))).isEqualTo(LocalDateTime.of(2026, 3, 1, 10, 15, 30, 123_000_000));

        String payload = (String) row.get("payload");
        assertThat(((Number) JsonPath.read(payload, "$.postId")).longValue()).isEqualTo(postId);
        assertThat(((Number) JsonPath.read(payload, "$.communityId")).longValue()).isEqualTo(communityId);
        assertThat((String) JsonPath.read(payload, "$.title")).isEqualTo(title);
        assertThat((String) JsonPath.read(payload, "$.body")).isEqualTo(text);
        assertThat((String) JsonPath.read(payload, "$.createdAt")).isEqualTo("2026-03-01T10:15:30.123Z");
        // exactly the five documented fields
        assertThat(JsonPath.<Map<String, Object>>read(payload, "$")).containsOnlyKeys(
                "postId", "communityId", "title", "body", "createdAt");
    }

    @Test
    void aFailureAfterBothInsertsRollsBackThePostAndTheOutboxRow() throws Exception {
        Session author = registerAndLogin();
        String title = "Must not survive " + System.nanoTime();
        int postsBefore = count("SELECT COUNT(*) FROM posts");
        int outboxBefore = count("SELECT COUNT(*) FROM outbox");

        PostCreationFailureInjector.failNext.set(true);
        postAs(author.token(), "/api/communities/" + SLUG + "/posts", postBody(title, "body"))
                .andExpect(status().isInternalServerError());
        PostCreationFailureInjector.failNext.set(false);

        // at the moment of the failure both rows had been inserted; neither is left
        assertThat(count("SELECT COUNT(*) FROM posts")).isEqualTo(postsBefore);
        assertThat(count("SELECT COUNT(*) FROM outbox")).isEqualTo(outboxBefore);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM posts WHERE title = :t").param("t", title)
                .query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM outbox WHERE CAST(payload AS CHAR) LIKE :t").param("t", "%" + title + "%")
                .query(Integer.class).single()).isZero();
    }
}
