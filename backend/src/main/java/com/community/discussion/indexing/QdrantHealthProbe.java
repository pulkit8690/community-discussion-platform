package com.community.discussion.indexing;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * A paused consumer makes no calls, so nothing would ever notice that Qdrant came back. This probe asks Qdrant for its
 * health about every 10 seconds, but only while the consumer is paused for "Qdrant is down", and resumes it on the
 * first healthy answer.
 */
@Component
@ConditionalOnIndexingConsumer
public class QdrantHealthProbe {

    private final QdrantIndex qdrant;
    private final IndexerPauseControl pause;

    public QdrantHealthProbe(QdrantIndex qdrant, IndexerPauseControl pause) {
        this.qdrant = qdrant;
        this.pause = pause;
    }

    @Scheduled(fixedDelayString = "${search.indexing.qdrant-probe-ms:10000}")
    public void probe() {
        if (pause.isPausedFor(IndexerPauseControl.Reason.QDRANT_DOWN) && qdrant.healthy()) {
            pause.clear(IndexerPauseControl.Reason.QDRANT_DOWN);
        }
    }
}
