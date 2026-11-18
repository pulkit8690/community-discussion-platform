package com.community.discussion.answer;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.timelimiter.TimeLimiter;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The real model client. It exists only when the feature is on AND a key and a model are set; otherwise there is no
 * {@link AnswerLlm} bean and the service answers UNAVAILABLE (the app starts fine with no key). Nothing here logs the key.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnExpression("${answer.enabled:false} and !'${answer.llm.api-key:}'.isBlank() and !'${answer.llm.model:}'.isBlank()")
class AnswerLlmConfig {

    static final double TEMPERATURE = 0.2;
    /** Room for the answer plus any hidden reasoning tokens of a reasoning model (they count against this cap). */
    static final int MAX_COMPLETION_TOKENS = 600;

    @Bean
    CircuitBreaker answerLlmBreaker(AnswerProperties properties) {
        AnswerProperties.Breaker b = properties.breaker();
        return CircuitBreaker.of("answer-llm", CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(b.windowSize())
                .minimumNumberOfCalls(b.minimumCalls())
                .failureRateThreshold(b.failureRatePercent())
                .waitDurationInOpenState(b.waitInOpenState())
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                .permittedNumberOfCallsInHalfOpenState(1)
                .build());
    }

    @Bean
    TimeLimiter answerLlmTimeLimiter(AnswerProperties properties) {
        return TimeLimiter.of("answer-llm", TimeLimiterConfig.custom()
                .timeoutDuration(properties.timeout())
                .cancelRunningFuture(true)
                .build());
    }

    @Bean
    AnswerLlm answerLlm(AnswerProperties properties, CircuitBreaker answerLlmBreaker, TimeLimiter answerLlmTimeLimiter) {
        AnswerLlm plain = new GroqAnswerLlm(chatModel(properties), properties.llm().model());
        return new ResilientAnswerLlm(plain, answerLlmBreaker, answerLlmTimeLimiter);
    }

    /** No SDK retries (a retry would stretch past the time limit); the SDK's own timeout matches ours so the socket is released too. */
    static ChatModel chatModel(AnswerProperties properties) {
        AnswerProperties.Llm llm = properties.llm();
        OpenAiChatOptions.Builder options = OpenAiChatOptions.builder()
                .baseUrl(sdkBaseUrl(llm.baseUrl()))
                .apiKey(llm.apiKey())
                .model(llm.model())
                .temperature(TEMPERATURE)
                .maxCompletionTokens(MAX_COMPLETION_TOKENS)
                .timeout(properties.timeout())
                .maxRetries(0);
        if (!llm.reasoningEffort().isBlank()) {
            options.reasoningEffort(llm.reasoningEffort().strip());
        }
        return OpenAiChatModel.builder().options(options.build()).build();
    }

    /** GROQ_BASE_URL is https://api.groq.com/openai; the OpenAI SDK appends /chat/completions, so the /v1 goes on here. */
    static String sdkBaseUrl(String configured) {
        String base = configured.strip().replaceAll("/+$", "");
        return base.endsWith("/v1") ? base : base + "/v1";
    }
}
