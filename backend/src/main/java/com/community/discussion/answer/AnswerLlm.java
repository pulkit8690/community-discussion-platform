package com.community.discussion.answer;

/** The one seam to the language model. Production talks to Groq through Spring AI; tests use a fake and never touch the network. */
public interface AnswerLlm {

    /** Returns the raw model text. Throws {@link AnswerLlmException} on any failure (HTTP error, timeout, empty reply). */
    String complete(String systemPrompt, String userPrompt);

    /**
     * Same call with an explicit time limit for THIS call only (used by the single retry, so both calls share one budget).
     * The default ignores the limit, which is right for a client that has no time limiter of its own.
     */
    default String complete(String systemPrompt, String userPrompt, java.time.Duration timeLimit) {
        return complete(systemPrompt, userPrompt);
    }

    /** The model name, for the response and for the cache key. */
    String modelName();

    class AnswerLlmException extends RuntimeException {
        public AnswerLlmException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
