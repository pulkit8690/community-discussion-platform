package com.community.discussion.indexing;

import com.community.discussion.outbox.PostCreatedPayload;
import org.apache.kafka.common.errors.SerializationException;
import org.apache.kafka.common.serialization.Deserializer;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns the bytes of an outbox record into a payload, strictly: anything that is not a JSON object with a post id
 * throws, and the ErrorHandlingDeserializer wrapped around this class turns that into a DeserializationException,
 * which the error handler sends straight to the dead-letter topic (no retries). Whether the title and body are present
 * depends on the event type (a post.deleted payload is just {postId}), so that check is the listener's job. Kafka creates it by name from the consumer
 * configuration, so it needs a public no-argument constructor.
 */
public class PostCreatedDeserializer implements Deserializer<PostCreatedPayload> {

    // a newer producer may add fields; ignoring unknown ones keeps an old consumer working. Jackson 3 (unlike 2) also
    // REJECTS a missing value for a primitive by default, and a post.deleted payload is just {postId}, so the primitives
    // that event leaves out (communityId) must be allowed to default to 0.
    private static final JsonMapper JSON = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .build();

    @Override
    public PostCreatedPayload deserialize(String topic, byte[] data) {
        if (data == null) {
            return null;
        }
        PostCreatedPayload payload;
        try {
            payload = JSON.readValue(data, PostCreatedPayload.class);
        } catch (RuntimeException e) {
            throw new SerializationException("post.created payload is not valid JSON for a post event", e);
        }
        if (payload == null || payload.postId() <= 0) {
            throw new SerializationException("outbox payload has no valid postId");
        }
        return payload;
    }
}
