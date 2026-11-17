package com.community.discussion.common;

/** The requested resource does not exist; rendered as a 404 ProblemDetail. The message is a fixed string. */
public class ResourceNotFoundException extends RuntimeException {

    public ResourceNotFoundException(String message) {
        super(message);
    }
}
