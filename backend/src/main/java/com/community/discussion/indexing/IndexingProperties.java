package com.community.discussion.indexing;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/** Tunables of the indexing pipeline. Every default is the production value; tests shrink the time-based ones. */
@ConfigurationProperties("search.indexing")
public record IndexingProperties(
        @DefaultValue("post.created") String topic,
        @DefaultValue("post.created.dlq") String dlqTopic,
        @DefaultValue Publisher publisher,
        @DefaultValue Breaker breaker,
        @DefaultValue Backoff backoff) {

    /** batchSize rows per transaction; ackTimeout bounds how long one batch waits for the broker. */
    public record Publisher(@DefaultValue("100") int batchSize, @DefaultValue("5s") Duration ackTimeout) {
    }

    /** The `embedding-indexer` circuit breaker around the embedding call. */
    public record Breaker(
            @DefaultValue("10") int windowSize,
            @DefaultValue("5") int minimumCalls,
            @DefaultValue("50") float failureRatePercent,
            @DefaultValue("10s") Duration waitInOpenState,
            @DefaultValue("2s") Duration callTimeout) {
    }

    /** Retry delays for transient failures: initial, doubling, capped. There is no maximum number of attempts. */
    public record Backoff(
            @DefaultValue("500ms") Duration initial,
            @DefaultValue("2.0") double multiplier,
            @DefaultValue("10s") Duration max) {
    }
}
