package com.community.discussion.indexing;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.InitializingBean;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The REAL all-MiniLM-L6-v2 model on a handful of paraphrase pairs: does the right post rank first, and how far below
 * the best does the runner-up score (the numbers behind the relative cut)? Tagged "onnx" and excluded from the default
 * verify (needs the model files); run it with {@code ./mvnw test -Ponnx}. It prints a table.
 */
@Tag("onnx")
class OnnxSearchQualityTest {

    private static final Map<String, String> POSTS = new LinkedHashMap<>();

    static {
        POSTS.put("cache", "Stale pages and TTLs: keeping a ranked list fast with Redis. We hold the first page for 45 seconds and evict it when a post is created.");
        POSTS.put("breaker", "Protecting the API from a flaky dependency: stop calling it after repeated failures and fall back to something simpler.");
        POSTS.put("sourdough", "Sourdough starter troubleshooting: why it smells like acetone and how often to feed it.");
        POSTS.put("index", "Why is my MySQL query slow? A composite index on community and created time turned a full scan into a range scan.");
        POSTS.put("vectors", "Embeddings and nearest neighbour search: storing 384-dimensional vectors and ranking by cosine similarity.");
    }

    private static String modelDir() {
        String fromEnv = System.getenv("MODEL_DIR");
        if (fromEnv != null && !fromEnv.isBlank()) {
            return fromEnv;
        }
        return Files.isRegularFile(Path.of("models/all-MiniLM-L6-v2/model.onnx")) ? "models" : "../spikes/models";
    }

    @Test
    void theRightPostRanksFirstForParaphrasedQueriesAndTheMarginIsReported() throws Exception {
        EmbeddingModel model = new LocalEmbeddingConfig().localEmbeddingModel(modelDir());
        ((InitializingBean) model).afterPropertiesSet();
        Map<String, float[]> vectors = new LinkedHashMap<>();
        POSTS.forEach((key, text) -> vectors.put(key, model.embed(text)));

        Map<String, String> queries = new LinkedHashMap<>();
        queries.put("how do I cache a feed", "cache");
        queries.put("what happens when a dependency keeps failing", "breaker");
        queries.put("best pizza dough", "sourdough");
        queries.put("my sql query takes forever", "index");
        queries.put("find similar documents by meaning", "vectors");

        System.out.println();
        System.out.printf("%-48s %-10s %8s %8s %8s%n", "query", "expected", "top", "second", "second/top");
        for (var query : queries.entrySet()) {
            float[] q = model.embed(query.getKey());
            String best = null;
            double top = -2, second = -2;
            for (var post : vectors.entrySet()) {
                double sim = cosine(q, post.getValue());
                if (sim > top) {
                    second = top;
                    top = sim;
                    best = post.getKey();
                } else if (sim > second) {
                    second = sim;
                }
            }
            System.out.printf("%-48s %-10s %8.3f %8.3f %8.2f%n", query.getKey(), best, top, second, second / top);
            assertThat(best).as(query.getKey()).isEqualTo(query.getValue());
        }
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
