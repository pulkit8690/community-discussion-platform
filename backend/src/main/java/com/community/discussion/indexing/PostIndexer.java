package com.community.discussion.indexing;

import com.community.discussion.outbox.PostCreatedPayload;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.timelimiter.TimeLimiter;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.stereotype.Component;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Indexes one post: embed title + body, then upsert the point. The embedding call runs through the `embedding-indexer`
 * circuit breaker with a 2 s time limit, so a model that hangs or fails stops being called (the breaker opens) and the
 * consumer pauses instead of hammering it.
 */
@Component
@ConditionalOnIndexingConsumer
public class PostIndexer {

    private final EmbeddingModel embeddingModel;
    private final QdrantIndex qdrant;
    private final CircuitBreaker breaker;
    private final TimeLimiter timeLimiter;
    /** Embedding runs on its own small pool so the time limiter can abandon a call that hangs. */
    private final ExecutorService embeddingCalls = Executors.newFixedThreadPool(2, new ThreadFactory() {
        private final AtomicInteger n = new AtomicInteger();

        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "embedding-call-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        }
    });

    public PostIndexer(EmbeddingModel embeddingModel, QdrantIndex qdrant,
                       @org.springframework.beans.factory.annotation.Qualifier("embeddingIndexerBreaker") CircuitBreaker breaker,
                       @org.springframework.beans.factory.annotation.Qualifier("embeddingIndexerTimeLimiter") TimeLimiter timeLimiter) {
        this.embeddingModel = embeddingModel;
        this.qdrant = qdrant;
        this.breaker = breaker;
        this.timeLimiter = timeLimiter;
    }

    /**
     * @throws CallNotPermittedException      the breaker is open: do not call the model at all
     * @throws EmbeddingUnavailableException  the model failed or timed out (counted by the breaker)
     * @throws QdrantUnavailableException     Qdrant did not answer
     */
    public void index(PostCreatedPayload post) {
        float[] vector = embed(post.title() + "\n\n" + post.body());
        qdrant.upsert(post.postId(), vector);
    }

    /** The post was deleted: forget it. No embedding is involved, so the breaker is not either. */
    public void forget(long postId) {
        qdrant.delete(postId);
    }

    private float[] embed(String text) {
        try {
            return breaker.executeCallable(() ->
                    timeLimiter.executeFutureSupplier(() -> embeddingCalls.submit(() -> embeddingModel.embed(text))));
        } catch (CallNotPermittedException e) {
            throw e;
        } catch (Exception e) {
            throw new EmbeddingUnavailableException("Embedding failed", e);
        }
    }
}
