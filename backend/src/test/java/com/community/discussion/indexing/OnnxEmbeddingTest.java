package com.community.discussion.indexing;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The REAL all-MiniLM-L6-v2 model, loaded through the same code the application uses (LocalEmbeddingConfig).
 * Tagged "onnx" and excluded from the default verify: it needs the 90 MB model files and, on the first ever run,
 * downloads the tokenizer's native library into ~/.djl.ai. Run it with:   ./mvnw test -Ponnx
 * The model folder is $MODEL_DIR, falling back to ../spikes/models (where the Week 0 spike keeps it).
 */
@Tag("onnx")
class OnnxEmbeddingTest {

    private static String modelDir() {
        String fromEnv = System.getenv("MODEL_DIR");
        if (fromEnv != null && !fromEnv.isBlank()) {
            return fromEnv;
        }
        return Files.isRegularFile(Path.of("models/all-MiniLM-L6-v2/model.onnx")) ? "models" : "../spikes/models";
    }

    @Test
    void theRealModelGives384DimensionalVectorsThatRankAParaphraseAboveAnUnrelatedText() throws Exception {
        EmbeddingModel model = new LocalEmbeddingConfig().localEmbeddingModel(modelDir());

        float[] query = model.embed("how do I cache a feed");
        float[] paraphrase = model.embed("Stale pages and TTLs: keeping a ranked list fast with Redis. We hold the first page for 45 seconds.");
        float[] unrelated = model.embed("Sourdough starter troubleshooting: why it smells like acetone and how often to feed it.");

        assertThat(query).hasSize(384);
        assertThat(cosine(query, paraphrase)).as("paraphrase").isGreaterThan(cosine(query, unrelated));
        // the same text embeds to the same direction, but NOT bit for bit: the runtime sums floats on several threads
        assertThat(cosine(model.embed("how do I cache a feed"), query)).as("same text, same direction").isGreaterThan(0.9999);

        // a post body can be 10,000 characters, far more than the model's input window: that must not throw
        String longPost = "Why is my feed slow? " + "Hot ranking is computed in SQL at query time and the cache protects page one. ".repeat(125);
        assertThat(longPost.length()).isGreaterThan(9_000);
        assertThat(model.embed(longPost)).as("a very long text").hasSize(384);
    }

    /**
     * The application embeds with OnnxSentenceEmbeddingModel (pooling in plain Java, no PyTorch engine). Spring AI's own
     * TransformersEmbeddingModel is the reference: same model file, same tokenizer, so the vectors must agree.
     */
    @Test
    void ourModelProducesTheSameVectorsAsSpringAiTransformers() throws Exception {
        EmbeddingModel ours = new LocalEmbeddingConfig().localEmbeddingModel(modelDir());
        java.nio.file.Path dir = Path.of(modelDir(), "all-MiniLM-L6-v2").toAbsolutePath();
        org.springframework.ai.transformers.TransformersEmbeddingModel reference = new org.springframework.ai.transformers.TransformersEmbeddingModel();
        reference.setModelResource(dir.resolve("model.onnx").toUri().toString());
        reference.setTokenizerResource(dir.resolve("tokenizer.json").toUri().toString());
        reference.setDisableCaching(true);
        reference.afterPropertiesSet();

        String longPost = "Why is my feed slow? " + "Hot ranking is computed in SQL at query time and the cache protects page one. ".repeat(125);
        for (String text : new String[]{"how do I cache a feed", "Sourdough starter troubleshooting: why it smells like acetone.", "x", longPost}) {
            double similarity = cosine(ours.embed(text), reference.embed(text));
            System.out.printf("cosine(ours, spring-ai) for %d characters: %.6f%n", text.length(), similarity);
            assertThat(similarity).as(text.substring(0, Math.min(30, text.length()))).isGreaterThan(0.9999);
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
