package com.community.discussion.indexing;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** The outbox publisher half of indexing. On by default when indexing is on; {@code search.indexing.publisher.enabled=false} turns it off. */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@ConditionalOnIndexing
@ConditionalOnProperty(prefix = "search.indexing.publisher", name = "enabled", havingValue = "true", matchIfMissing = true)
public @interface ConditionalOnIndexingPublisher {
}
