package com.boot4.spikes;

import io.qdrant.client.QdrantClient;
import io.qdrant.client.QdrantGrpcClient;
import org.springframework.ai.document.Document;
import org.springframework.ai.transformers.TransformersEmbeddingModel;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.qdrant.QdrantVectorStore;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Spike 3: Spring AI EmbeddingModel + QdrantVectorStore.
 * Upserts posts under deterministic UUIDs (idempotent), searches with a paraphrased query,
 * and prints raw scores so minScore can be tuned later.
 */
public class Spike3Qdrant {

    static final String COLLECTION = "spike3_minilm_384";

    public static void main(String[] args) throws Exception {
        String dir = "file:models/all-MiniLM-L6-v2/";
        TransformersEmbeddingModel embedding = new TransformersEmbeddingModel();
        embedding.setModelResource(dir + "model.onnx");
        embedding.setTokenizerResource(dir + "tokenizer.json");
        embedding.setDisableCaching(true);
        embedding.afterPropertiesSet();

        QdrantClient client = new QdrantClient(
                QdrantGrpcClient.newBuilder(args.length > 0 ? args[0] : "localhost", 6334, false).build());
        QdrantVectorStore store = QdrantVectorStore.builder(client, embedding)
                .collectionName(COLLECTION)
                .initializeSchema(true)
                .build();
        store.afterPropertiesSet();

        String[][] posts = {
                {"1", "Stale pages and TTLs: keeping a ranked list fast with Redis. We hold the first page of the listing for 45 seconds and only evict it when a new submission is committed."},
                {"2", "Why we store raw vote totals and compute ranking at query time. A stored hotness value goes stale every minute."},
                {"3", "Outbox pattern: write the event in the same transaction as the row, publish it afterwards."},
                {"4", "Circuit breaker states explained: closed, open and half-open, and what automatic transition means."},
                {"5", "Sourdough starter troubleshooting: why it smells like acetone and how often to feed it."},
                {"6", "Choosing a cheap hiking boot for wet trails in autumn."},
        };
        List<Document> docs = java.util.Arrays.stream(posts)
                .map(p -> new Document(uuid(p[0]), p[1], Map.of("postId", Long.parseLong(p[0]))))
                .toList();

        store.add(docs);
        long afterFirst = client.countAsync(COLLECTION).get();
        store.add(docs); // same ids again: must be an upsert, not duplicates
        long afterSecond = client.countAsync(COLLECTION).get();
        System.out.printf("points after 1st add=%d, after 2nd add (same ids)=%d  -> %s%n", afterFirst, afterSecond,
                afterFirst == afterSecond ? "IDEMPOTENT" : "DUPLICATED");

        for (String q : new String[]{"how do I cache a feed", "what happens when a dependency keeps failing", "best pizza dough"}) {
            System.out.println("\nquery: \"" + q + "\"");
            List<Document> hits = store.similaritySearch(SearchRequest.builder().query(q).topK(3).build());
            for (Document d : hits) {
                String text = d.getText();
                System.out.printf("  score=%.3f postId=%s  %s%n", d.getScore(), d.getMetadata().get("postId"),
                        text.substring(0, Math.min(70, text.length())));
            }
        }
        client.close();
        embedding.close();
    }

    static String uuid(String postId) {
        return UUID.nameUUIDFromBytes(("post-" + postId).getBytes(StandardCharsets.UTF_8)).toString();
    }
}
