package com.community.discussion.indexing;

/** The embedding call failed or timed out. Transient: counted by the circuit breaker, retried, never dead-lettered. */
public class EmbeddingUnavailableException extends RuntimeException {

    public EmbeddingUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
