package com.community.discussion.common;

/** The request conflicts with the current state (a taken slug, a deleted target); rendered as a 409 ProblemDetail with this title. */
public class ConflictException extends RuntimeException {

    private final String title;

    public ConflictException(String title, String message) {
        super(message);
        this.title = title;
    }

    public String title() {
        return title;
    }
}
