package com.community.discussion.indexing;

import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.transformers.TransformersEmbeddingModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Profile `local`: the all-MiniLM-L6-v2 sentence model (384 dimensions) running in-process on ONNX, no API key and no
 * network once the files are on disk. Built by hand from the spring-ai-transformers core module (not its starter), so
 * nothing about it is configured unless this profile and search.indexing.enabled are both on.
 *
 * <p>The model files are not in the repository (the model is 90 MB): `scripts/fetch-model.sh` downloads and verifies them
 * into {@code ${MODEL_DIR:./models}/all-MiniLM-L6-v2/}. The first embedding also makes the tokenizer library download
 * its native files into ~/.djl.ai (about 250 MB, once); a container image will bake that in.
 *
 * <p>The `openai` profile (1536 dimensions, its own collection posts_openai_1536) is a stub: only its settings file exists.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnIndexing
@Profile("local")
class LocalEmbeddingConfig {

    @Bean
    EmbeddingModel localEmbeddingModel(@Value("${search.embedding.model-dir:./models}") String modelDir) {
        Path dir = Path.of(modelDir, "all-MiniLM-L6-v2").toAbsolutePath();
        Path model = dir.resolve("model.onnx");
        Path tokenizer = dir.resolve("tokenizer.json");
        if (!Files.isRegularFile(model) || !Files.isRegularFile(tokenizer)) {
            throw new IllegalStateException("Embedding model files not found in " + dir
                    + ". Run scripts/fetch-model.sh (or set MODEL_DIR to the folder that contains all-MiniLM-L6-v2/).");
        }
        TransformersEmbeddingModel embedding = new TransformersEmbeddingModel();
        embedding.setModelResource(model.toUri().toString());
        embedding.setTokenizerResource(tokenizer.toUri().toString());
        embedding.setDisableCaching(true); // the files are already local; do not copy them again
        return embedding; // Spring calls afterPropertiesSet (loads the model) and close() on shutdown
    }
}
