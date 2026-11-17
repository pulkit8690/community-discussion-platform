package com.community.discussion.indexing;

import com.community.discussion.support.AbstractIntegrationTest;
import io.qdrant.client.QdrantClient;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;

import static org.assertj.core.api.Assertions.assertThat;

/** The core profile (indexing off, the default) has no Kafka listener, publisher, Qdrant client or embedding model. */
class IndexingDisabledTest extends AbstractIntegrationTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void withoutTheFlagNoIndexingBeanExists() {
        for (Class<?> type : new Class<?>[]{OutboxPublisher.class, OutboxCleanup.class, PostCreatedListener.class, PostIndexer.class,
                QdrantIndex.class, QdrantClient.class, EmbeddingModel.class, IndexerPauseControl.class, RecordSender.class}) {
            assertThat(context.getBeanNamesForType(type)).as(type.getSimpleName()).isEmpty();
        }
        assertThat(context.getBean(KafkaListenerEndpointRegistry.class).getListenerContainerIds()).isEmpty();
    }
}
