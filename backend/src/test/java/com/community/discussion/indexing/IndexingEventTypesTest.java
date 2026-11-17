package com.community.discussion.indexing;

import com.community.discussion.support.AbstractIndexingTest;
import com.community.discussion.support.FakeEmbeddingModel;
import io.qdrant.client.grpc.Points.GetPoints;
import io.qdrant.client.grpc.Points.RetrievedPoint;
import io.qdrant.client.PointIdFactory;
import io.qdrant.client.WithPayloadSelectorFactory;
import io.qdrant.client.WithVectorsSelectorFactory;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The consumer routes on the outbox event type, which the publisher sends as the event-type record header:
 * post.created and post.updated embed and upsert, post.deleted removes the point. One test per type, plus the
 * rules around them (idempotent delete, a record with no header, an unknown type), all on the real pipeline.
 */
class IndexingEventTypesTest extends AbstractIndexingTest {

    private float[] vectorOf(long postId) throws Exception {
        GetPoints request = GetPoints.newBuilder()
                .setCollectionName(qdrantProperties.collection())
                .addIds(PointIdFactory.id(PointIds.forPost(postId)))
                .setWithPayload(WithPayloadSelectorFactory.enable(false))
                .setWithVectors(WithVectorsSelectorFactory.enable(true))
                .build();
        RetrievedPoint point = qdrant.retrieveAsync(request, Duration.ofSeconds(5)).get().getFirst();
        List<Float> values = point.getVectors().getVector().getDense().getDataList();
        float[] vector = new float[values.size()];
        for (int i = 0; i < vector.length; i++) {
            vector[i] = values.get(i);
        }
        return vector;
    }

    @Test
    void postCreatedEmbedsAndUpsertsThePoint() throws Exception {
        long postId = syntheticPostId();

        publishEvent("post.created", postId, eventJson(postId, "Created", "a new post"));

        awaitIndexed(postId);
        assertThat(pointsForPost(postId)).isEqualTo(1);
        assertThat(pointById(postId)).isNotNull();
    }

    @Test
    void postUpdatedReplacesTheVectorUnderTheSamePointId() throws Exception {
        long postId = syntheticPostId();
        publishEvent("post.created", postId, eventJson(postId, "Before", "the original text"));
        awaitIndexed(postId);
        float[] before = vectorOf(postId);

        publishEvent("post.updated", postId, eventJson(postId, "After", "the edited text"));

        float[] expected = new FakeEmbeddingModel().embed("After\n\nthe edited text");
        await().atMost(WAIT).untilAsserted(() -> assertThat(vectorOf(postId)).isNotEqualTo(before));
        assertThat(cosine(vectorOf(postId), expected)).as("now the vector of the new text").isGreaterThan(0.999);
        assertThat(pointsForPost(postId)).as("still exactly one point").isEqualTo(1);
    }

    @Test
    void postDeletedRemovesThePointAndIsIdempotent() throws Exception {
        long postId = syntheticPostId();
        long neverIndexed = syntheticPostId();
        long sentinel = syntheticPostId();
        publishEvent("post.created", postId, eventJson(postId, "Doomed", "will be deleted"));
        awaitIndexed(postId);

        publishEvent("post.deleted", postId, "{\"postId\": " + postId + "}");
        await().atMost(WAIT).until(() -> pointsForPost(postId) == 0);
        assertThat(pointById(postId)).isNull();

        publishEvent("post.deleted", postId, "{\"postId\": " + postId + "}");               // deleted a second time
        publishEvent("post.deleted", neverIndexed, "{\"postId\": " + neverIndexed + "}");     // never existed in the index
        publishEvent("post.created", sentinel, eventJson(sentinel, "Sentinel", "indexed after the deletes"));
        awaitIndexed(sentinel); // one partition, in order: nothing blocked, nothing went to the dead-letter topic for them
        assertThat(readTopic("post.created.dlq").stream().filter(r -> r.key() != null
                && (r.key().equals(Long.toString(postId)) || r.key().equals(Long.toString(neverIndexed))))).isEmpty();
    }

    @Test
    void aRecordWithoutTheHeaderIsTreatedAsPostCreated() throws Exception {
        long postId = syntheticPostId();

        publishRaw(postId, eventJson(postId, "Old record", "published before the header existed"));

        awaitIndexed(postId);
    }

    @Test
    void anUnknownEventTypeGoesToTheDeadLetterTopicAndTheNextRecordIsIndexed() throws Exception {
        long weird = syntheticPostId();
        long valid = syntheticPostId();

        publishEvent("post.exploded", weird, eventJson(weird, "Unknown type", "body"));
        publishEvent("post.created", valid, eventJson(valid, "After the unknown", "still indexed"));

        awaitIndexed(valid);
        await().atMost(WAIT).untilAsserted(() -> {
            List<ConsumerRecord<String, String>> dead = readTopic("post.created.dlq").stream()
                    .filter(r -> Long.toString(weird).equals(r.key())).toList();
            assertThat(dead).hasSize(1);
        });
        assertThat(pointsForPost(weird)).isZero();
    }

    /** End to end through the API: deleting a post writes post.deleted, the publisher sends it, the consumer forgets the point. */
    @Test
    void deletingAPostThroughTheApiRemovesItsPointFromTheIndex() throws Exception {
        Session author = registerAndLogin();
        long postId = createPost(author, "Indexed then deleted " + System.nanoTime(), "to be forgotten");
        awaitIndexed(postId);

        mvc.perform(delete("/api/posts/" + postId).header("Authorization", "Bearer " + author.token()))
                .andExpect(status().isNoContent());

        await().atMost(WAIT).until(() -> pointsForPost(postId) == 0);
        await().atMost(WAIT).untilAsserted(() -> assertThat(jdbc.sql(
                "SELECT published FROM outbox WHERE aggregate_id = :id AND event_type = 'post.deleted'")
                .param("id", postId).query(Boolean.class).single()).isTrue());
        // the record on the topic carries the type as a header
        List<ConsumerRecord<String, String>> onTopic = readTopic("post.created").stream()
                .filter(r -> Long.toString(postId).equals(r.key())).toList();
        assertThat(onTopic).extracting(r -> new String(r.headers().lastHeader("event-type").value()))
                .containsExactly("post.created", "post.deleted");
    }

    private static double cosine(float[] a, float[] b) {
        double dot = 0, na = 0, nb = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        return dot / (Math.sqrt(na) * Math.sqrt(nb));
    }
}
