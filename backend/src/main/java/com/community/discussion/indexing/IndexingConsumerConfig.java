package com.community.discussion.indexing;

import com.community.discussion.outbox.PostCreatedPayload;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.timelimiter.TimeLimiter;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.Serializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.serializer.DelegatingByTypeSerializer;
import org.springframework.util.backoff.ExponentialBackOff;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;

/** The consumer side: the error policy (dead letters for poison, endless backoff for transient), the breaker and the time limiter. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnIndexingConsumer
class IndexingConsumerConfig {

    /**
     * The error policy, and the line between the two kinds of failure:
     * <ul>
     *   <li><b>Poison</b> (bytes that are not a post event, rejected by the ErrorHandlingDeserializer as a
     *       DeserializationException, which this handler never retries): published to the dead-letter topic, offset
     *       committed, the NEXT record is processed.</li>
     *   <li><b>Transient</b> (embedding or Qdrant unavailable, an open breaker): retried with exponential backoff
     *       and NO maximum number of attempts. Because the back-off never runs out, the recoverer is never called
     *       for them, so they can never reach the dead-letter topic. The record stays uncommitted until it succeeds.</li>
     * </ul>
     */
    @Bean
    DefaultErrorHandler indexingErrorHandler(KafkaOperations<Object, Object> dlqKafkaTemplate, IndexingProperties properties) {
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(dlqKafkaTemplate,
                (record, exception) -> new TopicPartition(properties.dlqTopic(), -1));
        ExponentialBackOff backOff = new ExponentialBackOff(properties.backoff().initial().toMillis(), properties.backoff().multiplier());
        backOff.setMaxInterval(properties.backoff().max().toMillis());
        DefaultErrorHandler handler = new DefaultErrorHandler(recoverer, backOff);
        // not bad bytes (the deserializer step handles those) but a record that can never be processed
        handler.addNotRetryableExceptions(PoisonEventException.class);
        handler.setCommitRecovered(true);
        return handler;
    }

    /**
     * The dead-letter producer. A poison record's original bytes (byte[]) and a payload that parsed but failed
     * (PostCreatedPayload) both have to be written back, so the serializer is chosen by the value's type.
     */
    @Bean
    KafkaOperations<Object, Object> dlqKafkaTemplate(KafkaProperties kafka) {
        JsonMapper json = JsonMapper.builder().build();
        Serializer<Object> byType = new DelegatingByTypeSerializer(Map.of(
                byte[].class, new ByteArraySerializer(),
                String.class, new StringSerializer(),
                PostCreatedPayload.class, (Serializer<PostCreatedPayload>) (topic, payload) -> json.writeValueAsBytes(payload)));
        return new KafkaTemplate<>(new DefaultKafkaProducerFactory<>(kafka.buildProducerProperties(), byType, byType));
    }

    /** Named `embedding-indexer`; opens on repeated embedding failures, moves to HALF_OPEN by itself after the wait. */
    @Bean
    CircuitBreaker embeddingIndexerBreaker(IndexingProperties properties) {
        IndexingProperties.Breaker b = properties.breaker();
        return CircuitBreaker.of("embedding-indexer", CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(b.windowSize())
                .minimumNumberOfCalls(b.minimumCalls())
                .failureRateThreshold(b.failureRatePercent())
                .waitDurationInOpenState(b.waitInOpenState())
                // without this an OPEN breaker would stay open while the consumer is paused: a paused consumer makes no calls
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                .permittedNumberOfCallsInHalfOpenState(1)
                .build());
    }

    @Bean
    TimeLimiter embeddingIndexerTimeLimiter(IndexingProperties properties) {
        return TimeLimiter.of("embedding-indexer", TimeLimiterConfig.custom()
                .timeoutDuration(properties.breaker().callTimeout())
                .cancelRunningFuture(true)
                .build());
    }
}
