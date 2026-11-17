package com.community.discussion.support;

import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A deterministic stand-in for the real model: the same text always gives the same unit-length 384-dimensional vector,
 * instantly, with no model files. A test can make it fail on demand to exercise the circuit breaker.
 */
public class FakeEmbeddingModel implements EmbeddingModel {

    public static final int DIMENSIONS = 384;

    private volatile boolean failing;
    private final AtomicInteger calls = new AtomicInteger();
    private final java.util.Map<String, float[]> pinned = new java.util.concurrent.ConcurrentHashMap<>();

    /** Makes this exact text embed to the given vector, so a test controls the cosine similarity between texts. */
    public void pin(String text, float[] vector) {
        pinned.put(text, vector.clone());
    }

    public void setFailing(boolean failing) {
        this.failing = failing;
    }

    public int calls() {
        return calls.get();
    }

    @Override
    public EmbeddingResponse call(EmbeddingRequest request) {
        List<Embedding> embeddings = new ArrayList<>();
        int index = 0;
        for (String text : request.getInstructions()) {
            embeddings.add(new Embedding(vectorFor(text), index++));
        }
        return new EmbeddingResponse(embeddings);
    }

    @Override
    public float[] embed(String text) {
        return vectorFor(text);
    }

    @Override
    public float[] embed(Document document) {
        return vectorFor(document.getText());
    }

    @Override
    public int dimensions() {
        return DIMENSIONS;
    }

    private float[] vectorFor(String text) {
        calls.incrementAndGet();
        if (failing) {
            throw new IllegalStateException("embedding model unavailable (injected by the test)");
        }
        float[] fixed = pinned.get(text);
        if (fixed != null) {
            return fixed.clone();
        }
        Random random = new Random(text.hashCode());
        float[] vector = new float[DIMENSIONS];
        double norm = 0;
        for (int i = 0; i < DIMENSIONS; i++) {
            vector[i] = (float) random.nextGaussian();
            norm += vector[i] * vector[i];
        }
        float scale = (float) (1.0 / Math.sqrt(norm));
        for (int i = 0; i < DIMENSIONS; i++) {
            vector[i] *= scale;
        }
        return vector;
    }
}
