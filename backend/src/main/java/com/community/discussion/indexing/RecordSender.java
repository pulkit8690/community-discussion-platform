package com.community.discussion.indexing;

import java.util.concurrent.CompletableFuture;

/**
 * What the outbox publisher needs from a message broker: send one keyed record and tell me, later, whether the broker
 * acknowledged it. The production implementation is Kafka; tests plug in a stub that acknowledges only some records.
 */
public interface RecordSender {

    /**
     * @param eventType the outbox event_type (post.created, post.updated, post.deleted); it travels as a record header
     *                  so the consumer can route without parsing the payload
     * @return a future that completes normally only once the broker has acknowledged the record
     */
    CompletableFuture<?> send(String eventType, String key, String value);
}
