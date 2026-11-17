package com.community.discussion.indexing;

import io.qdrant.client.PointIdFactory;
import io.qdrant.client.QdrantClient;
import io.qdrant.client.ValueFactory;
import io.qdrant.client.VectorsFactory;
import io.qdrant.client.grpc.Collections.Distance;
import io.qdrant.client.grpc.Collections.VectorParams;
import io.qdrant.client.grpc.Points.PointStruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** The Qdrant collection for the active embedding profile (posts_local_384 and so on), created on first use if missing. */
@Component
@ConditionalOnIndexingConsumer
public class QdrantIndex {

    private static final Logger log = LoggerFactory.getLogger(QdrantIndex.class);

    private final QdrantClient client;
    private final QdrantProperties properties;
    private volatile boolean collectionReady;

    public QdrantIndex(QdrantClient client, QdrantProperties properties) {
        this.client = client;
        this.properties = properties;
    }

    /**
     * Upserts the post's point under its deterministic UUID with payload {postId}. The collection is created lazily
     * here, not at startup, so the application can start while Qdrant is down (the consumer is simply paused).
     */
    public void upsert(long postId, float[] vector) {
        if (vector.length != properties.dimensions()) {
            throw new IllegalStateException("embedding has " + vector.length + " dimensions, collection "
                    + properties.collection() + " expects " + properties.dimensions());
        }
        try {
            ensureCollection();
            PointStruct point = PointStruct.newBuilder()
                    .setId(PointIdFactory.id(PointIds.forPost(postId)))
                    .setVectors(VectorsFactory.vectors(vector))
                    .putAllPayload(Map.of("postId", ValueFactory.value(postId)))
                    .build();
            await(client.upsertAsync(properties.collection(), List.of(point)));
        } catch (ExecutionException | TimeoutException | RuntimeException e) {
            // RuntimeException covers gRPC channel errors that surface synchronously
            throw new QdrantUnavailableException("Qdrant upsert failed for post " + postId, unwrap(e));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new QdrantUnavailableException("Interrupted while upserting post " + postId, e);
        }
    }

    /**
     * Removes the post's point. Idempotent: deleting a point that is not there (never indexed, or already deleted) is
     * not an error. The collection is created first if missing, so a delete that arrives before anything was ever
     * indexed does not fail on a collection that does not exist yet.
     */
    public void delete(long postId) {
        try {
            ensureCollection();
            await(client.deleteAsync(properties.collection(), List.of(PointIdFactory.id(PointIds.forPost(postId)))));
        } catch (ExecutionException | TimeoutException | RuntimeException e) {
            throw new QdrantUnavailableException("Qdrant delete failed for post " + postId, unwrap(e));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new QdrantUnavailableException("Interrupted while deleting post " + postId, e);
        }
    }

    /** Forget that the collection was seen to exist, so the next call checks (and recreates it if it was wiped). */
    public void resetCollectionState() {
        collectionReady = false;
    }

    /** True when Qdrant answers its health check; never throws. Used by the probe that resumes a paused consumer. */
    public boolean healthy() {
        try {
            await(client.healthCheckAsync(properties.callTimeout()));
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (ExecutionException | TimeoutException | RuntimeException e) {
            return false;
        }
    }

    private void ensureCollection() throws ExecutionException, InterruptedException, TimeoutException {
        if (collectionReady) {
            return;
        }
        String name = properties.collection();
        if (!await(client.collectionExistsAsync(name))) {
            VectorParams params = VectorParams.newBuilder()
                    .setSize(properties.dimensions())
                    .setDistance(Distance.Cosine)
                    .build();
            try {
                await(client.createCollectionAsync(name, params));
                log.info("Created Qdrant collection {} ({} dimensions, cosine)", name, properties.dimensions());
            } catch (ExecutionException e) {
                // another instance may have created it between the check and now
                if (!await(client.collectionExistsAsync(name))) {
                    throw e;
                }
            }
        }
        collectionReady = true;
    }

    private <T> T await(com.google.common.util.concurrent.ListenableFuture<T> future)
            throws ExecutionException, InterruptedException, TimeoutException {
        // the client has its own gRPC deadline; this outer bound only protects against a channel that never completes
        return future.get(properties.callTimeout().toMillis() + 2_000, TimeUnit.MILLISECONDS);
    }

    private static Throwable unwrap(Throwable e) {
        return e instanceof ExecutionException && e.getCause() != null ? e.getCause() : e;
    }
}
