package com.community.discussion.indexing;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.Set;

/**
 * Pauses and resumes the listener container, for two independent reasons, and resumes only when neither holds.
 *
 * <p>A paused container keeps polling (so heartbeats continue and the consumer stays in its group, no rebalance), but
 * receives no records and commits nothing new, so unprocessed records are neither lost nor skipped. Nothing sleeps in
 * the listener: it just stops being fed.
 *
 * <ul>
 *   <li>BREAKER_OPEN: set when the embedding breaker opens, cleared when it moves to HALF_OPEN (the breaker moves
 *       there on its own after its wait time, so a paused consumer cannot leave it open forever). The next record is
 *       then the trial call.</li>
 *   <li>QDRANT_DOWN: set when an upsert finds Qdrant unreachable, cleared by {@link QdrantHealthProbe}.</li>
 * </ul>
 */
@Component
@ConditionalOnIndexingConsumer
public class IndexerPauseControl {

    public static final String LISTENER_ID = "embedding-indexer";

    public enum Reason { BREAKER_OPEN, QDRANT_DOWN }

    private static final Logger log = LoggerFactory.getLogger(IndexerPauseControl.class);

    private final KafkaListenerEndpointRegistry registry;
    private final Set<Reason> reasons = EnumSet.noneOf(Reason.class);

    public IndexerPauseControl(KafkaListenerEndpointRegistry registry,
                               @Qualifier("embeddingIndexerBreaker") CircuitBreaker breaker) {
        this.registry = registry;
        breaker.getEventPublisher().onStateTransition(event -> {
            switch (event.getStateTransition().getToState()) {
                case OPEN, FORCED_OPEN -> pause(Reason.BREAKER_OPEN);
                case HALF_OPEN, CLOSED -> clear(Reason.BREAKER_OPEN);
                default -> { }
            }
        });
    }

    public synchronized void pause(Reason reason) {
        boolean added = reasons.add(reason);
        MessageListenerContainer container = registry.getListenerContainer(LISTENER_ID);
        if (container != null) {
            container.pause(); // idempotent
        }
        if (added) {
            log.warn("Indexing consumer paused: {}", reason);
        }
    }

    public synchronized void clear(Reason reason) {
        if (!reasons.remove(reason)) {
            return;
        }
        if (reasons.isEmpty()) {
            MessageListenerContainer container = registry.getListenerContainer(LISTENER_ID);
            if (container != null) {
                container.resume();
            }
            log.info("Indexing consumer resumed (was paused: {})", reason);
        } else {
            log.info("{} cleared; the consumer stays paused for {}", reason, reasons);
        }
    }

    public synchronized boolean isPausedFor(Reason reason) {
        return reasons.contains(reason);
    }
}
