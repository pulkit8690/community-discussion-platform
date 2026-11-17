package com.community.discussion.indexing;

/**
 * A record that can never be processed, however often it is retried: an unknown event type, or a post.created or
 * post.updated payload with no title or body. The error handler sends it to the dead-letter topic at once.
 */
public class PoisonEventException extends RuntimeException {

    public PoisonEventException(String message) {
        super(message);
    }
}
