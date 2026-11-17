package com.boot4.compat;

import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Spring AI starters wire: Qdrant VectorStore + local ONNX (transformers) EmbeddingModel.
 * No live Qdrant needed: the client connects lazily. Live round trip is spike 3.
 */
@SpringBootTest(properties = {
        // model.onnx is a 90 MB LFS object; the default URI downloads it from GitHub at startup.
        // Local files make the test (and later the Docker image) independent of that download.
        "spring.ai.embedding.transformer.onnx.model-uri=file:models/all-MiniLM-L6-v2/model.onnx",
        "spring.ai.embedding.transformer.tokenizer.uri=file:models/all-MiniLM-L6-v2/tokenizer.json"
})
public class SpringAiQdrantTest {

    @Autowired
    private VectorStore vectorStore;

    @Autowired
    private EmbeddingModel embeddingModel;

    @Test
    void qdrantVectorStoreAndTransformersEmbeddingModelAreWired() {
        assertTrue(vectorStore.getClass().getName().contains("Qdrant"), vectorStore.getClass().getName());
        assertTrue(embeddingModel.getClass().getName().contains("Transformers"), embeddingModel.getClass().getName());
    }
}
