package com.community.discussion.indexing;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Everything that talks to Kafka, Qdrant or an embedding model is switched on by ONE property,
 * {@code search.indexing.enabled=true}. Without it none of those beans exist, so the core profile (MySQL and Redis
 * only) starts and runs exactly as before, with no broker, no vector database and no model.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@ConditionalOnProperty(prefix = "search.indexing", name = "enabled", havingValue = "true")
public @interface ConditionalOnIndexing {
}
