package com.community.discussion.indexing;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Where Qdrant is and which collection holds this profile's vectors. The collection name carries the profile and
 * the dimension (posts_local_384, posts_openai_1536) because vectors from different models are not comparable.
 * {@code port} is the gRPC port (6334), not the REST one.
 */
@ConfigurationProperties("search.qdrant")
public record QdrantProperties(
        @DefaultValue("localhost") String host,
        @DefaultValue("6334") int port,
        @DefaultValue("posts_local_384") String collection,
        @DefaultValue("384") int dimensions,
        @DefaultValue("3s") Duration callTimeout) {
}
