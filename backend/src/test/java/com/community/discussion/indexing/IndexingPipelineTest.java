package com.community.discussion.indexing;

import com.community.discussion.support.AbstractIndexingTest;
import com.community.discussion.support.RedisFreezer;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.qdrant.client.grpc.Points.RetrievedPoint;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The whole pipeline, with real Redpanda and Qdrant: outbox row -> publisher -> topic -> consumer -> embedding -> point.
 * The embedding model is the deterministic fake, which a test can switch to failing.
 */
class IndexingPipelineTest extends AbstractIndexingTest {

    private static final String DLQ = "post.created.dlq";

    @Test
    void aPostCreatedThroughTheApiIsPublishedAndIndexedUnderItsDeterministicUuid() throws Exception {
        Session author = registerAndLogin();
        String title = "Indexed end to end " + System.nanoTime();
        long postId = createPost(author, title, "How do I cache a feed with Redis?");

        awaitIndexed(postId);

        // the point has the deterministic id and the {postId} payload
        RetrievedPoint point = pointById(postId);
        assertThat(point).as("point stored under UUID.nameUUIDFromBytes(\"post:\" + id)").isNotNull();
        assertThat(point.getPayloadMap().get("postId").getIntegerValue()).isEqualTo(postId);
        assertThat(point.getPayloadMap()).containsOnlyKeys("postId");

        // the outbox row was acknowledged by the broker and marked published (read back as a Boolean)
        await().atMost(WAIT).untilAsserted(() -> assertThat(jdbc.sql("SELECT published FROM outbox WHERE aggregate_id = :id")
                .param("id", postId).query(Boolean.class).single()).isTrue());

        // and the record really is on the topic, keyed by the post id, carrying the stored payload
        List<ConsumerRecord<String, String>> onTopic = readTopic("post.created").stream()
                .filter(r -> Long.toString(postId).equals(r.key())).toList();
        assertThat(onTopic).hasSize(1);
        assertThat((String) com.jayway.jsonpath.JsonPath.read(onTopic.get(0).value(), "$.title")).isEqualTo(title);
    }

    @Test
    void aRedeliveredEventStillLeavesExactlyOnePoint() throws Exception {
        long postId = syntheticPostId();
        long sentinel = syntheticPostId();
        String event = eventJson(postId, "Delivered twice", "the same event, again");

        publishRaw(postId, event);
        awaitIndexed(postId);
        publishRaw(postId, event);                       // the same event delivered a second time
        publishRaw(postId, event);                       // and a third
        publishRaw(sentinel, eventJson(sentinel, "Sentinel", "indexed after the duplicates"));
        awaitIndexed(sentinel);                          // one partition, in order: the duplicates were consumed before this

        assertThat(pointsForPost(postId)).isEqualTo(1);
        assertThat(pointById(postId)).isNotNull();
    }

    @Test
    void aPoisonRecordGoesToTheDeadLetterTopicAndTheNextValidRecordIsStillIndexed() throws Exception {
        long poisonKey = syntheticPostId();
        long validId = syntheticPostId();
        String poison = "this is {not valid json for a post event";

        publishRaw(poisonKey, poison);
        publishRaw(poisonKey, "{\"postId\": " + poisonKey + "}"); // valid JSON, but no title or body: also poison
        publishRaw(validId, eventJson(validId, "After the poison", "still indexed"));

        awaitIndexed(validId); // the poison did not block the partition
        await().atMost(WAIT).untilAsserted(() -> {
            List<ConsumerRecord<String, String>> dead = readTopic(DLQ).stream().filter(r -> Long.toString(poisonKey).equals(r.key())).toList();
            assertThat(dead).extracting(ConsumerRecord::value).contains(poison); // the original bytes, unchanged
            assertThat(dead).hasSize(2);
        });
        assertThat(pointsForPost(poisonKey)).isZero();
    }

    @Test
    void whenEmbeddingKeepsFailingTheBreakerOpensTheConsumerPausesNothingIsDeadLetteredAndItRecovers() throws Exception {
        long postId = syntheticPostId();
        int deadLettersBefore = readTopic(DLQ).size();

        embedding.setFailing(true);
        publishRaw(postId, eventJson(postId, "Model is down", "this record must survive the outage"));

        await().atMost(WAIT).until(() -> breaker.getState() == CircuitBreaker.State.OPEN || container().isContainerPaused());
        await().atMost(WAIT).until(() -> container().isContainerPaused());
        assertThat(pointsForPost(postId)).isZero();
        assertThat(readTopic(DLQ)).as("a transient failure never reaches the dead-letter topic").hasSize(deadLettersBefore);

        embedding.setFailing(false); // the model is back; the breaker half-opens by itself after 1 s, with no traffic needed
        awaitIndexed(postId);

        await().atMost(WAIT).until(() -> !container().isPauseRequested() && breaker.getState() == CircuitBreaker.State.CLOSED);
        assertThat(readTopic(DLQ)).hasSize(deadLettersBefore);
    }

    @Test
    void whenQdrantIsStoppedTheConsumerPausesAndTheProbeResumesItWhenQdrantReturns() throws Exception {
        long postId = syntheticPostId();
        // make sure the collection exists first, so the outage is on the upsert and not on creating the collection
        long warm = syntheticPostId();
        publishRaw(warm, eventJson(warm, "Warm up", "creates the collection"));
        awaitIndexed(warm);

        RedisFreezer freezer = new RedisFreezer(qdrantContainer); // docker pause: the port stays, nothing answers
        freezer.freeze();
        try {
            publishRaw(postId, eventJson(postId, "Qdrant is down", "waits for Qdrant"));
            await().atMost(WAIT).until(() -> container().isContainerPaused());
            assertThat(readTopic(DLQ).stream().filter(r -> Long.toString(postId).equals(r.key()))).isEmpty();
        } finally {
            freezer.thaw();
        }

        awaitIndexed(postId); // the ~0.5 s probe saw Qdrant healthy again, resumed the container, and the record went through
        await().atMost(WAIT).until(() -> !container().isPauseRequested());
        assertThat(pointsForPost(postId)).isEqualTo(1);
    }

    /** The "create a post" API call is what feeds the publisher; a rolled-back post must not publish anything. */
    @Test
    void aRolledBackPostNeverReachesTheTopic() throws Exception {
        Session author = registerAndLogin();
        long before = readTopic("post.created").size();

        com.community.discussion.support.PostCreationFailureInjector.failNext.set(true);
        try {
            mvc.perform(post("/api/communities/java/posts").contentType(MediaType.APPLICATION_JSON)
                            .header("Authorization", "Bearer " + author.token())
                            .content(postBody("Rolled back, never published", "body")))
                    .andExpect(status().isInternalServerError());
        } finally {
            com.community.discussion.support.PostCreationFailureInjector.failNext.set(false);
        }

        Thread.sleep(1500); // several publisher ticks
        assertThat(readTopic("post.created")).hasSize((int) before);
        assertThat(count("SELECT COUNT(*) FROM outbox WHERE CAST(payload AS CHAR) LIKE '%Rolled back, never published%'")).isZero();
    }
}
