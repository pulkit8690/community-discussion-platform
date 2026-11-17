package com.community.discussion.indexing;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.CompletableFuture;

/** Sends to the post.created topic with the idempotent, acks=all producer configured in application.yml. */
@Component
@ConditionalOnIndexingPublisher
class KafkaRecordSender implements RecordSender {

    private final KafkaTemplate<String, String> template;
    private final String topic;

    KafkaRecordSender(@Qualifier("outboxKafkaTemplate") KafkaTemplate<String, String> template, IndexingProperties properties) {
        this.template = template;
        this.topic = properties.topic();
    }

    @Override
    public CompletableFuture<?> send(String key, String value) {
        return template.send(topic, key, value);
    }
}
