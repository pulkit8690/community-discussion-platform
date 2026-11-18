package com.community.discussion.answer;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.List;

/**
 * AI Answer tunables ({@code answer.*}). The feature is OFF unless {@code answer.enabled=true}. The API key is never given
 * a value in the repo: it comes from the GROQ_API_KEY environment variable.
 *
 * <p>{@code trustForwardedFor}: use X-Forwarded-For for the rate-limit key only when the request itself comes from one of
 * {@code trustedProxies} (addresses or CIDR ranges); otherwise the socket address is used.
 */
@ConfigurationProperties("answer")
public record AnswerProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("6") int maxPosts,
        @DefaultValue("1200") int maxBodyChars,
        @DefaultValue("10m") Duration cacheTtl,
        @DefaultValue("8s") Duration timeout,
        @DefaultValue("false") boolean trustForwardedFor,
        @DefaultValue List<String> trustedProxies,
        @DefaultValue RateLimit rateLimit,
        @DefaultValue Breaker breaker,
        @DefaultValue Llm llm) {

    public AnswerProperties {
        if (maxPosts < 1 || maxPosts > 8) {
            throw new IllegalArgumentException("answer.max-posts must be 1 to 8, was " + maxPosts);
        }
        if (trustForwardedFor && trustedProxies.stream().allMatch(String::isBlank)) {
            throw new IllegalArgumentException("answer.trust-forwarded-for=true needs answer.trusted-proxies (the proxy addresses)");
        }
    }

    public record RateLimit(@DefaultValue("10") int perMinute) {
    }

    /** The `answer-llm` circuit breaker around the model call. */
    public record Breaker(
            @DefaultValue("10") int windowSize,
            @DefaultValue("5") int minimumCalls,
            @DefaultValue("50") float failureRatePercent,
            @DefaultValue("30s") Duration waitInOpenState) {
    }

    /** OpenAI-compatible endpoint (Groq). {@code apiKey} and {@code model} are blank until the environment sets them. */
    public record Llm(
            @DefaultValue("") String apiKey,
            @DefaultValue("https://api.groq.com/openai") String baseUrl,
            @DefaultValue("") String model,
            /* Optional reasoning_effort for reasoning models such as openai/gpt-oss-20b ("low" keeps the hidden reasoning small).
               Blank = not sent, which is right for models that do not take it. */
            @DefaultValue("") String reasoningEffort) {

        public boolean configured() {
            return !apiKey.isBlank() && !model.isBlank();
        }
    }
}
