package com.community.discussion.indexing;

import com.community.discussion.outbox.PostCreatedPayload;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

/**
 * Consumes post.created (group embedding-indexer) and indexes each post.
 *
 * <p>It routes on the event-type header of the outbox row: post.created and post.updated embed and upsert,
 * post.deleted deletes the point.
 *
 * <p>What an exception means is decided by the error handler (see IndexingConsumerConfig): a malformed payload never
 * reaches this method (it is dead-lettered by the deserializer step), a PoisonEventException is dead-lettered at once,
 * and every other exception that comes out of here is TRANSIENT: the record is redelivered with exponential backoff and is never dead-lettered, so a model or Qdrant outage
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
    public void onPostEvent(ConsumerRecord<String, PostCreatedPayload> record) {
        PostCreatedPayload payload = record.value();
        String type = eventType(record);
        try {
            switch (type) {
                // created and updated are the same operation: embed title + body and upsert the point under the post's
                // deterministic id, so an update replaces the vector in place and a redelivery changes nothing
                case PostEventTypes.CREATED, PostEventTypes.UPDATED -> {
                    if (payload.title() == null || payload.body() == null) {
                        throw new PoisonEventException(type + " payload for post " + payload.postId() + " has no title or body");
                    }
                    indexer.index(payload);
                }
                // deleted: remove the point; idempotent, a missing point is fine
                case PostEventTypes.DELETED -> indexer.forget(payload.postId());
                default -> throw new PoisonEventException("unknown outbox event type " + type);
            }
        } catch (CallNotPermittedException e) {
            pause.pause(IndexerPauseControl.Reason.BREAKER_OPEN);
            throw e;
        } catch (QdrantUnavailableException e) {
            pause.pause(IndexerPauseControl.Reason.QDRANT_DOWN);
            throw e;
        }
    }

    /** The event-type header; a record without one (published before the header existed) is a post.created. */
    private static String eventType(ConsumerRecord<String, ?> record) {
        Header header = record.headers().lastHeader(PostEventTypes.HEADER);
        return header == null ? PostEventTypes.CREATED : new String(header.value(), StandardCharsets.UTF_8);
    }
}
