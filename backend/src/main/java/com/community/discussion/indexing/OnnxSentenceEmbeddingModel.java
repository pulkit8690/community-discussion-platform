package com.community.discussion.indexing;

import ai.djl.huggingface.tokenizers.Encoding;
import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A sentence-embedding model (all-MiniLM-L6-v2, 384 dimensions) running in-process: the DJL Hugging Face tokenizer turns
 * text into token ids, ONNX Runtime runs the transformer, and the token vectors are mean-pooled with the attention mask.
 * It is a Spring AI {@link EmbeddingModel}, so the rest of the application only sees that interface.
 *
 * <p><b>Why not Spring AI's TransformersEmbeddingModel?</b> It does the same thing, but it does its 6 pooling operations
 * through DJL's NDArray API, which loads the PyTorch engine and makes the first embedding download about 430 MB of libtorch
 * natives. Pooling in plain Java removes that engine from the classpath and from the container image (1.8 GB down to well
 * under 1 GB) for identical vectors; {@code OnnxEmbeddingTest} (tagged onnx) compares the two on real text.
 *
 * <p>Calls are serialized by a lock: one embedding is a few milliseconds and the callers (the indexing consumer and search)
 * are a handful of threads, so a lock is simpler than reasoning about native-library thread safety.
 */
public class OnnxSentenceEmbeddingModel implements EmbeddingModel, AutoCloseable {

    static final int DIMENSIONS = 384;

    private final OrtEnvironment environment;
    private final OrtSession session;
    private final HuggingFaceTokenizer tokenizer;
    private final Object lock = new Object();

    public OnnxSentenceEmbeddingModel(Path modelFile, Path tokenizerFile) {
        try {
            this.environment = OrtEnvironment.getEnvironment();
            this.session = environment.createSession(modelFile.toString(), new OrtSession.SessionOptions());
            this.tokenizer = HuggingFaceTokenizer.newInstance(tokenizerFile);
        } catch (OrtException | IOException e) {
            throw new IllegalStateException("Cannot load the embedding model from " + modelFile, e);
        }
    }

    @Override
    public EmbeddingResponse call(EmbeddingRequest request) {
        List<Embedding> embeddings = new ArrayList<>();
        int index = 0;
        for (String text : request.getInstructions()) {
            embeddings.add(new Embedding(embed(text), index++));
        }
        return new EmbeddingResponse(embeddings);
    }

    @Override
    public float[] embed(Document document) {
        return embed(document.getText());
    }

    @Override
    public float[] embed(String text) {
        synchronized (lock) {
            Encoding encoding = tokenizer.encode(text);
            long[] ids = encoding.getIds();
            long[] mask = encoding.getAttentionMask();
            long[] types = encoding.getTypeIds();
            Map<String, OnnxTensor> inputs = new HashMap<>();
            try {
                inputs.put("input_ids", OnnxTensor.createTensor(environment, new long[][]{ids}));
                inputs.put("attention_mask", OnnxTensor.createTensor(environment, new long[][]{mask}));
                if (session.getInputNames().contains("token_type_ids")) {
                    inputs.put("token_type_ids", OnnxTensor.createTensor(environment, new long[][]{types}));
                }
                try (OrtSession.Result result = session.run(inputs)) {
                    float[][][] hidden = (float[][][]) result.get(0).getValue(); // [batch=1][tokens][384]
                    return meanPool(hidden[0], mask);
                }
            } catch (OrtException e) {
                throw new IllegalStateException("Embedding failed", e);
            } finally {
                inputs.values().forEach(OnnxTensor::close);
            }
        }
    }

    /** Mean of the token vectors, counting only tokens the attention mask keeps (padding is ignored). */
    static float[] meanPool(float[][] tokenVectors, long[] attentionMask) {
        float[] sum = new float[DIMENSIONS];
        double count = 0;
        for (int t = 0; t < tokenVectors.length; t++) {
            if (attentionMask[t] == 0) {
                continue;
            }
            count++;
            for (int d = 0; d < DIMENSIONS; d++) {
                sum[d] += tokenVectors[t][d];
            }
        }
        double divisor = Math.max(count, 1e-9);
        for (int d = 0; d < DIMENSIONS; d++) {
            sum[d] = (float) (sum[d] / divisor);
        }
        return sum;
    }

    @Override
    public int dimensions() {
        return DIMENSIONS;
    }

    @Override
    public void close() {
        synchronized (lock) {
            tokenizer.close();
            try {
                session.close();
            } catch (OrtException e) {
                // shutting down: nothing useful to do
            }
        }
    }
}
