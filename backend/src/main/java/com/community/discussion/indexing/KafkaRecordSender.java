package com.community.discussion.indexing;

import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.List;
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
    public CompletableFuture<?> send(String eventType, String key, String value) {
        ProducerRecord<String, String> record = new ProducerRecord<>(topic, null, key, value,
                List.of(new RecordHeader(PostEventTypes.HEADER, eventType.getBytes(StandardCharsets.UTF_8))));
        return template.send(record);
    }
}
