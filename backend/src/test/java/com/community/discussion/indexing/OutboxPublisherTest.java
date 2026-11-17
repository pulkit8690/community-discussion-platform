package com.community.discussion.indexing;

import com.community.discussion.support.AbstractIntegrationTest;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The outbox publisher against the real database with a stub broker (no Kafka needed): only acknowledged rows are
 * marked, the rest stay and are retried, and the housekeeping rules hold. Runs in the core context, where the
 * scheduled publisher does not exist, so these tests call it directly.
 */
class OutboxPublisherTest extends AbstractIntegrationTest {

    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private PlatformTransactionManager transactions;

    @BeforeEach
    void emptyOutbox() {
        // other test classes leave unpublished rows behind; a batch takes the OLDEST rows, so start from nothing
        jdbc.sql("DELETE FROM outbox").update();
    }

    private long insertRow(long aggregateId, boolean published, Instant createdAt) {
        return insertRow(aggregateId, published, createdAt, "post.created");
    }

    private long insertRow(long aggregateId, boolean published, Instant createdAt, String eventType) {
        var keys = new org.springframework.jdbc.support.GeneratedKeyHolder();
        jdbc.sql("INSERT INTO outbox (aggregate_id, event_type, payload, created_at, published) "
                        + "VALUES (:a, :type, :p, :c, :pub)")
                .param("a", aggregateId).param("type", eventType).param("p", "{\"postId\": " + aggregateId + "}")
                .param("c", LocalDateTime.ofInstant(createdAt, ZoneOffset.UTC)).param("pub", published ? 1 : 0)
                .update(keys);
        return keys.getKey().longValue();
    }

    private boolean isPublished(long id) {
        return jdbc.sql("SELECT published FROM outbox WHERE id = :id").param("id", id).query(Boolean.class).single();
    }

    /** A stub broker: acknowledges only the keys in {@code acked}; every other send fails. */
    private static class StubSender implements RecordSender {
        final Set<String> acked;
        final List<String> sentKeys = new CopyOnWriteArrayList<>();
        final List<String> sentTypes = new CopyOnWriteArrayList<>();

        StubSender(Set<String> acked) {
            this.acked = acked;
        }

        @Override
        public CompletableFuture<?> send(String eventType, String key, String value) {
            sentKeys.add(key);
            sentTypes.add(eventType);
            return acked.contains(key)
                    ? CompletableFuture.completedFuture("ack")
                    : CompletableFuture.failedFuture(new IllegalStateException("broker did not acknowledge " + key));
        }
    }

    private OutboxPublisher publisher(RecordSender sender, int batchSize, MeterRegistry meters) {
        return new OutboxPublisher(jdbc, transactions, sender, batchSize, Duration.ofSeconds(5), meters);
    }

    @Test
    void onlyTheRowsTheBrokerAcknowledgedAreMarkedPublishedAndTheOthersAreRetried() {
        List<Long> ids = new ArrayList<>();
        for (long aggregate = 1; aggregate <= 5; aggregate++) {
            // row 3 is a delete event: the event type must travel with the record
            ids.add(insertRow(aggregate, false, Instant.now(), aggregate == 3 ? "post.deleted" : "post.created"));
        }
        StubSender partial = new StubSender(Set.of("2", "4"));

        int marked = publisher(partial, 100, new SimpleMeterRegistry()).publishBatch();

        assertThat(marked).isEqualTo(2);
        assertThat(partial.sentKeys).containsExactly("1", "2", "3", "4", "5"); // key = the post id, in id order
        assertThat(partial.sentTypes).containsExactly("post.created", "post.created", "post.deleted", "post.created", "post.created");
        assertThat(ids.stream().filter(this::isPublished).toList()).containsExactly(ids.get(1), ids.get(3));
        assertThat(ids.stream().filter(id -> !isPublished(id)).toList()).containsExactly(ids.get(0), ids.get(2), ids.get(4));

        // the next tick, with a healthy broker, picks up exactly the three that were left
        StubSender healthy = new StubSender(Set.of("1", "3", "5"));
        assertThat(publisher(healthy, 100, new SimpleMeterRegistry()).publishBatch()).isEqualTo(3);
        assertThat(healthy.sentKeys).containsExactly("1", "3", "5");
        assertThat(ids).allMatch(this::isPublished);
    }

    @Test
    void aBatchIsAtMostBatchSizeRowsOldestFirstAndNothingIsMarkedWhenNothingIsAcknowledged() {
        for (long aggregate = 1; aggregate <= 7; aggregate++) {
            insertRow(aggregate, false, Instant.now());
        }
        StubSender deadBroker = new StubSender(Set.of());

        int marked = publisher(deadBroker, 3, new SimpleMeterRegistry()).publishBatch();

        assertThat(marked).isZero();
        assertThat(deadBroker.sentKeys).containsExactly("1", "2", "3");
        assertThat(count("SELECT COUNT(*) FROM outbox WHERE published = false")).isEqualTo(7);
    }

    @Test
    void theGaugeReportsTheNumberOfRowsStillWaitingForTheBroker() {
        MeterRegistry meters = new SimpleMeterRegistry();
        OutboxPublisher publisher = publisher(new StubSender(Set.of("1", "2")), 100, meters);
        for (long aggregate = 1; aggregate <= 3; aggregate++) {
            insertRow(aggregate, false, Instant.now());
        }
        insertRow(99, true, Instant.now()); // already published: not pending

        assertThat(meters.get("outbox_pending_count").gauge().value()).isEqualTo(3.0);
        publisher.publishBatch();
        assertThat(meters.get("outbox_pending_count").gauge().value()).isEqualTo(1.0);
    }

    @Test
    void cleanupDeletesOnlyPublishedRowsOlderThanSevenDays() {
        Instant now = Instant.now();
        long oldPublished = insertRow(1, true, now.minus(Duration.ofDays(8)));
        long recentPublished = insertRow(2, true, now.minus(Duration.ofDays(6)));
        long oldUnpublished = insertRow(3, false, now.minus(Duration.ofDays(30))); // never deleted: it has not been delivered
        long recentUnpublished = insertRow(4, false, now);

        int deleted = new OutboxCleanup(jdbc, java.time.Clock.systemUTC()).cleanup();

        assertThat(deleted).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM outbox WHERE id = " + oldPublished)).isZero();
        assertThat(count("SELECT COUNT(*) FROM outbox WHERE id IN (" + recentPublished + "," + oldUnpublished + "," + recentUnpublished + ")"))
                .isEqualTo(3);
    }

    private int count(String sql) {
        return jdbc.sql(sql).query(Integer.class).single();
    }
}
