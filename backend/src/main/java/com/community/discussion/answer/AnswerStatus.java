package com.community.discussion.answer;

/** What the answer endpoint produced. Only {@code ANSWERED} carries text; the frontend shows no card for UNAVAILABLE and DISABLED. */
public enum AnswerStatus {
    /** A short answer with at least one valid citation. */
    ANSWERED,
    /** Nothing relevant was found, or the model (or our validation) found that the posts do not contain the answer. */
    NO_ANSWER,
    /** The model call failed, timed out, or its breaker is open. */
    UNAVAILABLE,
    /** {@code answer.enabled=false}. */
    DISABLED
}
