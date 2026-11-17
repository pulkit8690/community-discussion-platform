package com.community.discussion.indexing;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Moves rows from the outbox table to the broker (plan ADR-1).
 *
 * <p>One transaction per batch: claim up to {@code batchSize} unpublished rows in id order with
 * {@code FOR UPDATE SKIP LOCKED}, send every one, wait (bounded) for the broker's acknowledgements, and mark ONLY the
 * acknowledged rows published. A row whose send failed or timed out is left unpublished and retried on the next tick.
 * The transaction (and so the row locks) stays open while the batch is in flight; that is accepted, and batchSize
 * keeps the window short. SKIP LOCKED means a second publisher would never block or double-send a claimed row.
 *
 * <p>Delivery is at least once: a crash after the broker acknowledged but before the commit re-sends the batch, and
 * the consumer's upsert under a deterministic point id makes that harmless.
 */
@Component
@ConditionalOnIndexingPublisher
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final RecordSender sender;
    private final int batchSize;
    private final Duration ackTimeout;

    @Autowired
    public OutboxPublisher(JdbcClient jdbc, PlatformTransactionManager transactionManager, RecordSender sender,
                           IndexingProperties properties, MeterRegistry meters) {
        this(jdbc, transactionManager, sender, properties.publisher().batchSize(), properties.publisher().ackTimeout(), meters);
    }

    /** Also used directly by tests, with a stub sender. */
    public OutboxPublisher(JdbcClient jdbc, PlatformTransactionManager transactionManager, RecordSender sender,
                           int batchSize, Duration ackTimeout, MeterRegistry meters) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactionManager);
        this.sender = sender;
        this.batchSize = batchSize;
        this.ackTimeout = ackTimeout;
        // Not exposed over HTTP yet (the metrics endpoint is not enabled); visible to tests and any registry added later.
        Gauge.builder("outbox_pending_count", this, OutboxPublisher::pendingCount)
                .description("Outbox rows not yet acknowledged by the broker")
                .register(meters);
    }

    /** fixedDelay, not fixedRate: the next run starts one delay after the previous one FINISHED, so a slow broker never stacks runs. */
    @Scheduled(fixedDelayString = "${search.indexing.publisher.fixed-delay-ms:1000}")
    public void publishScheduled() {
        try {
            publishBatch();
        } catch (RuntimeException e) {
            log.warn("Outbox publish tick failed, will retry: {}", e.toString());
        }
    }

    /** Publishes one batch; returns how many rows were acknowledged and marked published. */
    public int publishBatch() {
        Integer marked = transaction.execute(status -> {
            List<Row> rows = jdbc.sql("""
                            SELECT id, aggregate_id, event_type, CAST(payload AS CHAR) AS payload FROM outbox
                            WHERE published = false ORDER BY id LIMIT :limit FOR UPDATE SKIP LOCKED""")
                    .param("limit", batchSize)
                    .query((rs, n) -> new Row(rs.getLong("id"), rs.getLong("aggregate_id"), rs.getString("event_type"),
                            rs.getString("payload")))
                    .list();
            if (rows.isEmpty()) {
                return 0;
            }

            long deadline = System.nanoTime() + ackTimeout.toNanos();
            List<Row> inFlight = new ArrayList<>();
            List<CompletableFuture<?>> futures = new ArrayList<>();
            for (Row row : rows) {
                if (System.nanoTime() > deadline) {
                    break; // the broker is too slow (or down): do not spend minutes sending the rest of the batch
                }
                try {
                    futures.add(sender.send(row.eventType(), Long.toString(row.aggregateId()), row.payload()));
                    inFlight.add(row);
                } catch (RuntimeException e) {
                    log.warn("Outbox send to the broker failed for row {}: {}", row.id(), e.toString());
                    break;
                }
            }

            List<Long> acked = new ArrayList<>();
            for (int i = 0; i < futures.size(); i++) {
                if (awaitAck(futures.get(i), deadline)) {
                    acked.add(inFlight.get(i).id());
                }
            }
            if (!acked.isEmpty()) {
                jdbc.sql("UPDATE outbox SET published = true WHERE id IN (:ids)").param("ids", acked).update();
            }
            if (acked.size() < rows.size()) {
                log.warn("Outbox batch: {} of {} rows acknowledged; the rest stay and retry on the next tick",
                        acked.size(), rows.size());
            }
            return acked.size();
        });
        return marked == null ? 0 : marked;
    }

    private boolean awaitAck(CompletableFuture<?> future, long deadlineNanos) {
        long remaining = Math.max(deadlineNanos - System.nanoTime(), 1);
        try {
            future.get(remaining, TimeUnit.NANOSECONDS);
            return true;
        } catch (ExecutionException | TimeoutException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** Rows still waiting for the broker. Uses idx_outbox_published_id; never throws (a gauge must not). */
    public double pendingCount() {
        try {
            return jdbc.sql("SELECT COUNT(*) FROM outbox WHERE published = false").query(Long.class).single();
        } catch (RuntimeException e) {
            return Double.NaN;
        }
    }

    private record Row(long id, long aggregateId, String eventType, String payload) {
    }
}
