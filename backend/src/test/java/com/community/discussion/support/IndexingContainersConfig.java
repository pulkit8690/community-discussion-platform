package com.community.discussion.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.qdrant.QdrantContainer;
import org.testcontainers.redpanda.RedpandaContainer;

/**
 * Redpanda and Qdrant for the indexing tests, the same image tags as docker-compose.yml, plus the deterministic fake
 * embedding model. Spring starts the containers and then registers the dynamic properties that point the application at them.
 */
@TestConfiguration(proxyBeanMethods = false)
public class IndexingContainersConfig {

    public static final String REDPANDA_IMAGE = "docker.redpanda.com/redpandadata/redpanda:v26.2.7";
    public static final String QDRANT_IMAGE = "qdrant/qdrant:v1.18.3";

    @Bean
    RedpandaContainer redpanda() {
        return new RedpandaContainer(REDPANDA_IMAGE);
    }

    @Bean
    QdrantContainer qdrantContainer() {
        return new QdrantContainer(QDRANT_IMAGE);
    }

    @Bean
    DynamicPropertyRegistrar indexingEndpoints(RedpandaContainer redpanda, QdrantContainer qdrantContainer) {
        return registry -> {
            registry.add("spring.kafka.bootstrap-servers", redpanda::getBootstrapServers);
            registry.add("search.qdrant.host", qdrantContainer::getHost);
            registry.add("search.qdrant.port", qdrantContainer::getGrpcPort);
        };
    }

    /** @Primary so it wins over any real embedding model: the test context never loads ONNX. */
    @Bean
    @Primary
    FakeEmbeddingModel fakeEmbeddingModel() {
        return new FakeEmbeddingModel();
    }

    /** The AI Answer model stand-in: tests script its replies and read the prompts it received. No network, ever. */
    @Bean
    @Primary
    FakeAnswerLlm fakeAnswerLlm() {
        return new FakeAnswerLlm();
    }
}
