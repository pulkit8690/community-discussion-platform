package com.community.discussion.common;

/** The caller is authenticated but not allowed to do this (not the author, not the owner); rendered as a 403 ProblemDetail. */
public class ForbiddenException extends RuntimeException {

    public ForbiddenException(String message) {
        super(message);
    }
}
