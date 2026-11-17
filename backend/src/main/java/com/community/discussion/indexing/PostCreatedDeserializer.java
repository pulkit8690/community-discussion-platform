package com.community.discussion.indexing;

import com.community.discussion.outbox.PostCreatedPayload;
import org.apache.kafka.common.errors.SerializationException;
import org.apache.kafka.common.serialization.Deserializer;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns the bytes of a post.created record into a payload, strictly: anything that is not a complete payload throws,
 * and the ErrorHandlingDeserializer wrapped around this class turns that into a DeserializationException, which the
 * error handler sends straight to the dead-letter topic (no retries). Kafka creates it by name from the consumer
 * configuration, so it needs a public no-argument constructor.
 */
public class PostCreatedDeserializer implements Deserializer<PostCreatedPayload> {

    // a newer producer may add fields; ignoring unknown ones keeps an old consumer working
    private static final JsonMapper JSON = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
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
        if (payload == null || payload.postId() <= 0 || payload.title() == null || payload.body() == null) {
            throw new SerializationException("post.created payload is missing postId, title or body");
        }
        return payload;
    }
}
