package com.community.discussion.indexing;

/** Qdrant did not answer (down, frozen, timed out, refused). Transient: the record is retried and never dead-lettered. */
public class QdrantUnavailableException extends RuntimeException {

    public QdrantUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
