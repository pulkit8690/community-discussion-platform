package com.community.discussion.indexing;

import org.springframework.ai.embedding.EmbeddingModel;

/**
 * Run ONCE while the container image is built (never by the application): it loads the embedding model exactly as the
 * application does and embeds one sentence. The first use of the tokenizer library extracts its native library
 * (about 14 MB) into the user's ~/.djl.ai; baking that into the image means a fresh container needs no network and
 * its first search is fast. See backend/Dockerfile.
 *
 * <p>{@code java -cp app.jar -Dloader.main=com.community.discussion.indexing.ModelWarmup
 * org.springframework.boot.loader.launch.PropertiesLauncher <model-dir>}
 */
public final class ModelWarmup {

    private ModelWarmup() {
    }

    public static void main(String[] args) throws Exception {
        String modelDir = args.length > 0 ? args[0] : System.getenv().getOrDefault("MODEL_DIR", "./models");
        EmbeddingModel model = new LocalEmbeddingConfig().localEmbeddingModel(modelDir);
        long started = System.nanoTime();
        float[] vector = model.embed("warm up the tokenizer natives");
        System.out.println("warm-up embedding: " + vector.length + " dimensions in " + (System.nanoTime() - started) / 1_000_000 + " ms");
        if (vector.length != 384) {
            throw new IllegalStateException("expected 384 dimensions, got " + vector.length);
        }
        System.exit(0); // the model's native resources keep non-daemon threads alive otherwise
    }
}
