package com.community.discussion.indexing;

import io.qdrant.client.QdrantClient;
import io.qdrant.client.QdrantGrpcClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Producers, topics, Qdrant client and scheduling for the indexing pipeline. Only exists when search.indexing.enabled=true. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnIndexing
@EnableScheduling
@EnableConfigurationProperties({IndexingProperties.class, QdrantProperties.class})
class IndexingConfig {

    /** One partition: the order of events for the whole topic is preserved (the volume is tiny). */
    @Bean
    NewTopic postCreatedTopic(IndexingProperties properties) {
        return TopicBuilder.name(properties.topic()).partitions(1).replicas(1).build();
    }

    @Bean
    NewTopic postCreatedDlqTopic(IndexingProperties properties) {
        return TopicBuilder.name(properties.dlqTopic()).partitions(1).replicas(1).build();
    }

    /**
     * The outbox producer: String key and value, acks=all and enable.idempotence=true plus short timeouts, all from
     * spring.kafka.producer in application.yml. Declared here (not left to Boot) because the dead-letter producer
     * needs a different serializer, and Boot would then back off from creating either.
     */
    @Bean
    ProducerFactory<String, String> outboxProducerFactory(KafkaProperties kafka) {
        return new DefaultKafkaProducerFactory<>(kafka.buildProducerProperties());
    }

    @Bean
    KafkaTemplate<String, String> outboxKafkaTemplate(ProducerFactory<String, String> outboxProducerFactory) {
        return new KafkaTemplate<>(outboxProducerFactory);
    }

    @Bean(destroyMethod = "close")
    QdrantClient qdrantClient(QdrantProperties properties) {
        return new QdrantClient(QdrantGrpcClient.newBuilder(properties.host(), properties.port(), false)
                .withTimeout(properties.callTimeout())
                .build());
    }
}
