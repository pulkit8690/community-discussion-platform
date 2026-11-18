package com.community.discussion.outbox;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * Writes outbox rows. It must be called inside the business transaction: {@code MANDATORY} makes a call
 * outside one fail loudly, so an outbox row can never be committed on its own.
 *
 * <p>JdbcClient and JPA share the transaction's connection (JpaTransactionManager exposes it to the
 * DataSource), which OutboxAtomicityTest proves by rolling back after both inserts.
 */
@Component
public class OutboxWriter {

    public static final String POST_CREATED = "post.created";
    public static final String POST_UPDATED = "post.updated";
    public static final String POST_DELETED = "post.deleted";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public OutboxWriter(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /**
     * Trade-off, on purpose: the payload carries the whole post (title and body), not just the id. The Week 3
     * consumer can embed it without reading MySQL, so indexing does not add load to the primary and does not
     * race with a later edit. The price is that the payload is a copy that can go stale (posts cannot be edited
     * in the MVP, so it cannot today) and the outbox table holds a second copy of every post until the 7-day purge.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordPostCreated(PostCreatedPayload payload, Instant createdAt) {
        jdbc.sql("""
                        INSERT INTO outbox (aggregate_id, event_type, payload, created_at, published)
                        VALUES (:aggregateId, :eventType, :payload, :createdAt, 0)""")
                .param("aggregateId", payload.postId())
                .param("eventType", POST_CREATED)
                .param("payload", json.writeValueAsString(payload))
                // the connection's session zone is forced to UTC (see application.yml), so a UTC LocalDateTime is exact
                .param("createdAt", LocalDateTime.ofInstant(createdAt, ZoneOffset.UTC))
                .update();
    }

    /** The edited body must be re-embedded: the payload is the whole post again (title and the NEW body), same shape as post.created. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordPostUpdated(PostCreatedPayload payload, Instant at) {
        jdbc.sql("""
                        INSERT INTO outbox (aggregate_id, event_type, payload, created_at, published)
                        VALUES (:aggregateId, :eventType, :payload, :createdAt, 0)""")
                .param("aggregateId", payload.postId())
                .param("eventType", POST_UPDATED)
                .param("payload", json.writeValueAsString(payload))
                .param("createdAt", LocalDateTime.ofInstant(at, ZoneOffset.UTC))
                .update();
    }

    /**
     * The index must forget a deleted post. The payload is just {postId}: the consumer deletes the point under the
     * deterministic id and needs nothing else. Same rule as post.created: call it inside the deleting transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordPostDeleted(long postId, Instant createdAt) {
        jdbc.sql("""
                        INSERT INTO outbox (aggregate_id, event_type, payload, created_at, published)
                        VALUES (:aggregateId, :eventType, :payload, :createdAt, 0)""")
                .param("aggregateId", postId)
                .param("eventType", POST_DELETED)
                .param("payload", "{\"postId\": " + postId + "}")
                .param("createdAt", LocalDateTime.ofInstant(createdAt, ZoneOffset.UTC))
                .update();
    }
}
