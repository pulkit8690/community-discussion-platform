package com.community.discussion.indexing;

import com.community.discussion.outbox.PostCreatedPayload;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Consumes post.created (group embedding-indexer) and indexes each post.
 *
 * <p>What an exception means is decided by the error handler (see IndexingConsumerConfig): a malformed payload never
 * reaches this method (it is dead-lettered by the deserializer step), and every exception that does come out of here is
 * TRANSIENT: the record is redelivered with exponential backoff and is never dead-lettered, so a model or Qdrant outage
 * loses nothing. This method pauses the container when the cause is an open breaker or an unreachable Qdrant, so the
 * retries stop instead of spinning, and then rethrows so the offset is not advanced.
 */
@Component
@ConditionalOnIndexingConsumer
public class PostCreatedListener {

    private final PostIndexer indexer;
    private final IndexerPauseControl pause;

    public PostCreatedListener(PostIndexer indexer, IndexerPauseControl pause) {
        this.indexer = indexer;
        this.pause = pause;
    }

    @KafkaListener(id = IndexerPauseControl.LISTENER_ID, topics = "${search.indexing.topic:post.created}", groupId = IndexerPauseControl.LISTENER_ID)
    public void onPostCreated(ConsumerRecord<String, PostCreatedPayload> record) {
        try {
            indexer.index(record.value());
        } catch (CallNotPermittedException e) {
            pause.pause(IndexerPauseControl.Reason.BREAKER_OPEN);
            throw e;
        } catch (QdrantUnavailableException e) {
            pause.pause(IndexerPauseControl.Reason.QDRANT_DOWN);
            throw e;
        }
    }
}
