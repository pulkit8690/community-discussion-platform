package com.community.discussion.search;

import com.community.discussion.indexing.ConditionalOnIndexing;
import com.community.discussion.indexing.EmbeddingUnavailableException;
import com.community.discussion.indexing.QdrantProperties;
import com.community.discussion.indexing.QdrantUnavailableException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.timelimiter.TimeLimiter;
import io.qdrant.client.QdrantClient;
import io.qdrant.client.WithPayloadSelectorFactory;
import io.qdrant.client.grpc.Points.ScoredPoint;
import io.qdrant.client.grpc.Points.SearchPoints;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The vector half of search: embed the query through the `search-embedding` breaker (2 s limit), then ask Qdrant for the
 * nearest points. It knows nothing about MySQL; the caller hydrates the ids and falls back to keywords on any exception.
 */
@Component
@ConditionalOnIndexing
public class VectorSearcher {

    private static final AtomicInteger THREADS = new AtomicInteger();

    private final EmbeddingModel embeddingModel;
    private final QdrantClient qdrant;
    private final QdrantProperties qdrantProperties;
    private final CircuitBreaker breaker;
    private final TimeLimiter timeLimiter;
    /** Its own small pool so the time limiter can abandon an embedding call that hangs. */
    private final ExecutorService embeddingCalls = Executors.newFixedThreadPool(2, runnable -> {
        Thread t = new Thread(runnable, "search-embedding-" + THREADS.incrementAndGet());
        t.setDaemon(true);
        return t;
    });

    public VectorSearcher(EmbeddingModel embeddingModel, QdrantClient qdrant, QdrantProperties qdrantProperties,
                          @Qualifier("searchEmbeddingBreaker") CircuitBreaker breaker,
                          @Qualifier("searchEmbeddingTimeLimiter") TimeLimiter timeLimiter) {
        this.embeddingModel = embeddingModel;
        this.qdrant = qdrant;
        this.qdrantProperties = qdrantProperties;
        this.breaker = breaker;
        this.timeLimiter = timeLimiter;
    }

    /**
     * @throws CallNotPermittedException      the breaker is open: the model is not called at all
     * @throws EmbeddingUnavailableException  the model failed or timed out
     * @throws QdrantUnavailableException     Qdrant failed (down, timed out, or the collection does not exist yet)
     */
    public List<VectorHit> search(String query, int limit) {
        float[] vector = embed(query);
        List<Float> values = new ArrayList<>(vector.length);
        for (float v : vector) {
            values.add(v);
        }
        SearchPoints request = SearchPoints.newBuilder()
                .setCollectionName(qdrantProperties.collection())
                .addAllVector(values)
                .setLimit(limit)
                .setWithPayload(WithPayloadSelectorFactory.enable(true))
                .build();
        try {
            List<ScoredPoint> points = qdrant.searchAsync(request, qdrantProperties.callTimeout())
                    .get(qdrantProperties.callTimeout().toMillis() + 2_000, TimeUnit.MILLISECONDS);
            List<VectorHit> hits = new ArrayList<>(points.size());
            for (ScoredPoint point : points) {
                var postId = point.getPayloadMap().get("postId");
                if (postId != null) {
                    hits.add(new VectorHit(postId.getIntegerValue(), point.getScore()));
                }
            }
            return hits; // Qdrant returns them best first
        } catch (ExecutionException | TimeoutException | RuntimeException e) {
            throw new QdrantUnavailableException("Qdrant search failed", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new QdrantUnavailableException("Interrupted while searching Qdrant", e);
        }
    }

    private float[] embed(String text) {
        try {
            return breaker.executeCallable(() ->
                    timeLimiter.executeFutureSupplier(() -> embeddingCalls.submit(() -> embeddingModel.embed(text))));
        } catch (CallNotPermittedException e) {
            throw e;
        } catch (Exception e) {
            throw new EmbeddingUnavailableException("Query embedding failed", e);
        }
    }
}
