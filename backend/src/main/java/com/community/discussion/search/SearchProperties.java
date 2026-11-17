package com.community.discussion.search;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Search tunables ({@code search.*}). {@code relativeCut} keeps a hit only if its similarity is at least
 * relativeCut x the best hit similarity: an absolute minimum score does not work with MiniLM, whose cosine scores
 * are low and close together (see the README, "Search").
 */
@ConfigurationProperties("search")
public record SearchProperties(
        @DefaultValue("0.6") double relativeCut,
        @DefaultValue("10") int limit,
        @DefaultValue("3") int overFetch,
        @DefaultValue EmbeddingBreaker embeddingBreaker) {

    /** The `search-embedding` circuit breaker around the query embedding. */
    public record EmbeddingBreaker(
            @DefaultValue("10") int windowSize,
            @DefaultValue("5") int minimumCalls,
            @DefaultValue("50") float failureRatePercent,
            @DefaultValue("10s") Duration waitInOpenState,
            @DefaultValue("2s") Duration callTimeout) {
    }
}
