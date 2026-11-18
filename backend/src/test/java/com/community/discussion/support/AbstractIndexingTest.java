package com.community.discussion.support;

import com.community.discussion.indexing.IndexerPauseControl;
import com.community.discussion.indexing.PointIds;
import com.community.discussion.indexing.QdrantProperties;
import com.community.discussion.outbox.PostCreatedPayload;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.qdrant.client.ConditionFactory;
import io.qdrant.client.PointIdFactory;
import io.qdrant.client.QdrantClient;
import io.qdrant.client.WithPayloadSelectorFactory;
import io.qdrant.client.grpc.Common.Filter;
import io.qdrant.client.grpc.Points.GetPoints;
import io.qdrant.client.grpc.Points.RetrievedPoint;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.qdrant.QdrantContainer;
import org.testcontainers.redpanda.RedpandaContainer;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.awaitility.Awaitility.await;

/**
 * The full indexing pipeline against real MySQL, Redis, Redpanda and Qdrant containers, with the deterministic fake
 * embedding model. It is a separate Spring context (indexing switched on, short timings) with its own containers.
 * Every test class that extends it shares that one context.
 */
@TestPropertySource(properties = {
        "search.indexing.enabled=true",
        "search.indexing.publisher.fixed-delay-ms=200",
        "search.indexing.qdrant-probe-ms=500",
        // a tiny window so three failed embeddings open the breaker, and it half-opens after one second
        "search.indexing.breaker.window-size=3",
        "search.indexing.breaker.minimum-calls=3",
        "search.indexing.breaker.failure-rate-percent=50",
        "search.indexing.breaker.wait-in-open-state=1s",
        "search.indexing.breaker.call-timeout=2s",
        "search.indexing.backoff.initial=50ms",
        "search.indexing.backoff.max=200ms",
        "search.qdrant.call-timeout=1s",
        "app.admin.key=test-admin-key",
        "answer.enabled=true",
        // every test calls as the same loopback IP: the real limit (10/min) is tested on AnswerRateLimiter itself
        "answer.rate-limit.per-minute=100000"
})
@Import(IndexingContainersConfig.class)
public abstract class AbstractIndexingTest extends AbstractContentTest {

    protected static final Duration WAIT = Duration.ofSeconds(40);

    @Autowired
    protected FakeEmbeddingModel embedding;
    @Autowired
    protected QdrantClient qdrant;
    @Autowired
    protected QdrantProperties qdrantProperties;
    @Autowired
    protected RedpandaContainer redpanda;
    @Autowired
    protected QdrantContainer qdrantContainer;
    @Autowired
    protected KafkaListenerEndpointRegistry listeners;
    @Autowired
    @Qualifier("outboxKafkaTemplate")
    protected KafkaTemplate<String, String> producer;
    @Autowired
    @Qualifier("embeddingIndexerBreaker")
    protected CircuitBreaker breaker;
    @Autowired
    protected JsonMapper json;

    private static long nextSyntheticPostId = 9_000_000_000L;

    /** A post id that exists only in Kafka and Qdrant (not in MySQL), unique across the whole test run. */
    protected static synchronized long syntheticPostId() {
        return nextSyntheticPostId++;
    }

    @AfterEach
    void putThePipelineBackInOrder() {
        embedding.setFailing(false);
        // a test that froze Qdrant thaws it itself; this waits until nothing is left paused and the breaker is closed
        await().atMost(WAIT).until(() -> !container().isPauseRequested() && breaker.getState() == CircuitBreaker.State.CLOSED);
    }

    protected org.springframework.kafka.listener.MessageListenerContainer container() {
        return listeners.getListenerContainer(IndexerPauseControl.LISTENER_ID);
    }

    // ---- Kafka --------------------------------------------------------------------------------

    protected String eventJson(long postId, String title, String body) {
        return json.writeValueAsString(new PostCreatedPayload(postId, 1L, title, body, Instant.now()));
    }

    protected void publishRaw(long key, String value) throws Exception {
        producer.send("post.created", Long.toString(key), value).get(10, TimeUnit.SECONDS);
    }

    /** Publishes a record with the event-type header the outbox publisher would set. */
    protected void publishEvent(String eventType, long key, String value) throws Exception {
        var record = new org.apache.kafka.clients.producer.ProducerRecord<String, String>("post.created", null, Long.toString(key), value,
                List.of(new org.apache.kafka.common.header.internals.RecordHeader("event-type",
                        eventType.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        producer.send(record).get(10, TimeUnit.SECONDS);
    }

    /** Reads a whole topic from the beginning with a throwaway consumer group. */
    protected List<ConsumerRecord<String, String>> readTopic(String topic) {
        var props = new java.util.HashMap<String, Object>();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, redpanda.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "test-reader-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        List<ConsumerRecord<String, String>> all = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of(topic));
            long quietSince = System.nanoTime();
            long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
            while (System.nanoTime() < deadline) {
                var records = consumer.poll(Duration.ofMillis(500));
                if (records.isEmpty()) {
                    if (System.nanoTime() - quietSince > Duration.ofMillis(1500).toNanos() && !all.isEmpty()) {
                        break;
                    }
                    if (System.nanoTime() - quietSince > Duration.ofSeconds(4).toNanos()) {
                        break;
                    }
                } else {
                    records.forEach(all::add);
                    quietSince = System.nanoTime();
                }
            }
        }
        return all;
    }

    // ---- Qdrant -------------------------------------------------------------------------------

    /** How many points carry payload postId == id (0 if the collection does not exist yet). */
    protected long pointsForPost(long postId) {
        try {
            Filter filter = Filter.newBuilder().addMust(ConditionFactory.match("postId", postId)).build();
            return qdrant.countAsync(qdrantProperties.collection(), filter, true, Duration.ofSeconds(5)).get(8, TimeUnit.SECONDS);
        } catch (Exception e) {
            return 0;
        }
    }

    /** The point stored under the post's deterministic UUID, or null. */
    protected RetrievedPoint pointById(long postId) throws Exception {
        GetPoints request = GetPoints.newBuilder()
                .setCollectionName(qdrantProperties.collection())
                .addIds(PointIdFactory.id(PointIds.forPost(postId)))
                .setWithPayload(WithPayloadSelectorFactory.enable(true))
                .build();
        List<RetrievedPoint> found = qdrant.retrieveAsync(request, Duration.ofSeconds(5)).get(8, TimeUnit.SECONDS);
        return found.isEmpty() ? null : found.get(0);
    }

    protected void awaitIndexed(long postId) {
        await().atMost(WAIT).pollInterval(Duration.ofMillis(250)).until(() -> pointsForPost(postId) >= 1);
    }
}
