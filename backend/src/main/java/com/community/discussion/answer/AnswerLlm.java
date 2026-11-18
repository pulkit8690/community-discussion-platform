package com.community.discussion.answer;

/** The one seam to the language model. Production talks to Groq through Spring AI; tests use a fake and never touch the network. */
public interface AnswerLlm {

    /** Returns the raw model text. Throws {@link AnswerLlmException} on any failure (HTTP error, timeout, empty reply). */
    String complete(String systemPrompt, String userPrompt);

    /** The model name, for the response and for the cache key. */
    String modelName();

    class AnswerLlmException extends RuntimeException {
        public AnswerLlmException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
