package com.boot4.spikes;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;

import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;

/**
 * Spike 2: produce/consume round trip against Redpanda (--smp 1 --memory 512M) with the
 * settings the outbox publisher will use (acks=all, idempotent producer).
 */
public class Spike2Redpanda {

    public static void main(String[] args) throws Exception {
        String bootstrap = args.length > 0 ? args[0] : "localhost:19092";
        String topic = "post.created";
        int count = 100;

        Properties pp = new Properties();
        pp.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap);
        pp.put(ProducerConfig.ACKS_CONFIG, "all");
        pp.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, "true");
        pp.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        pp.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());

        Properties cp = new Properties();
        cp.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap);
        cp.put(ConsumerConfig.GROUP_ID_CONFIG, "spike2-" + System.nanoTime());
        cp.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        cp.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        cp.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        cp.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());

        long start = System.nanoTime();
        try (KafkaProducer<String, String> producer = new KafkaProducer<>(pp)) {
            for (int i = 0; i < count; i++) {
                // acked = the broker confirmed it; the real publisher marks the outbox row only after this
                producer.send(new ProducerRecord<>(topic, "post-" + i, "{\"postId\":" + i + "}")).get();
            }
        }
        long produceMs = (System.nanoTime() - start) / 1_000_000;

        Set<String> seen = new HashSet<>();
        long cStart = System.nanoTime();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(cp)) {
            consumer.subscribe(List.of(topic));
            long deadline = System.currentTimeMillis() + 30_000;
            while (seen.size() < count && System.currentTimeMillis() < deadline) {
                for (ConsumerRecord<String, String> r : consumer.poll(Duration.ofMillis(500))) {
                    seen.add(r.key());
                }
            }
            consumer.commitSync();
        }
        long consumeMs = (System.nanoTime() - cStart) / 1_000_000;

        System.out.printf("produced=%d acked in %d ms (sync, acks=all, idempotent)%n", count, produceMs);
        System.out.printf("consumed=%d distinct keys in %d ms%n", seen.size(), consumeMs);
        System.out.println(seen.size() == count ? "ROUND TRIP OK" : "ROUND TRIP INCOMPLETE");
        System.exit(seen.size() == count ? 0 : 1);
    }
}
