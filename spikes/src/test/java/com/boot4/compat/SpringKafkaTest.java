package com.boot4.compat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.KafkaTemplate;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Spring Kafka context loading test.
 */
@SpringBootTest(properties = {
        "spring.ai.model.embedding=none",
        "spring.ai.vectorstore.type=none"
})
public class SpringKafkaTest {

    @Autowired(required = false)
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired(required = false)
    private ConcurrentKafkaListenerContainerFactory<String, String> listenerContainerFactory;

    @Test
    void kafkaTemplateBeanExists() {
        assertNotNull(kafkaTemplate, "KafkaTemplate should be auto-configured with spring-kafka on classpath");
    }

    @Test
    void kafkaListenerContainerFactoryExists() {
        assertNotNull(listenerContainerFactory, "ConcurrentKafkaListenerContainerFactory should be auto-configured");
    }
}