package com.community.discussion.indexing;

import java.util.concurrent.CompletableFuture;

/**
 * What the outbox publisher needs from a message broker: send one keyed record and tell me, later, whether the broker
 * acknowledged it. The production implementation is Kafka; tests plug in a stub that acknowledges only some records.
 */
public interface RecordSender {

    /** The returned future completes normally only once the broker has acknowledged the record. */
    CompletableFuture<?> send(String key, String value);
}
