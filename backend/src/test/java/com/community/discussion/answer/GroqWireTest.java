package com.community.discussion.answer;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The real Spring AI OpenAI chat client against a local stand-in for Groq's API (a JDK HttpServer on localhost, so still
 * no network): the request path and headers, the body, the reply parsing, an HTTP error without retries, and the timeout.
 */
class GroqWireTest {

    private static final String KEY = "test-key-NOT-A-REAL-KEY";

    private HttpServer server;
    private final List<String> paths = new CopyOnWriteArrayList<>();
    private final List<String> auth = new CopyOnWriteArrayList<>();
    private final List<String> bodies = new CopyOnWriteArrayList<>();
    private final AtomicInteger requests = new AtomicInteger();
    private volatile int status = 200;
    private volatile long delayMillis;
    private volatile String content = "Use a TTL [1].";
    /** When set, request n gets replies.get(min(n, size-1)) instead of {@code content}. */
    private volatile List<String> replies;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        requests.incrementAndGet();
        paths.add(exchange.getRequestURI().getPath());
        auth.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
        bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        if (delayMillis > 0) {
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        List<String> scripted = replies;
        String body = scripted == null ? content : scripted.get(Math.min(requests.get() - 1, scripted.size() - 1));
        String json = status == 200
                ? "{\"id\":\"c1\",\"object\":\"chat.completion\",\"created\":1,\"model\":\"m\",\"choices\":[{\"index\":0,"
                + "\"message\":{\"role\":\"assistant\",\"content\":\"" + body + "\"},\"finish_reason\":\"stop\"}],"
                + "\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1,\"total_tokens\":2}}"
                : "{\"error\":{\"message\":\"boom\",\"type\":\"server_error\"}}";
        byte[] out = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, out.length);
        exchange.getResponseBody().write(out);
        exchange.close();
    }

    private AnswerLlm client(Duration timeout) {
        return client(timeout, "");
    }

    private AnswerLlm client(Duration timeout, String reasoningEffort) {
        AnswerProperties props = new AnswerProperties(true, 6, 1200, Duration.ofMinutes(10), timeout, false, List.of(),
                new AnswerProperties.RateLimit(10), new AnswerProperties.Breaker(10, 5, 50, Duration.ofSeconds(30)),
                new AnswerProperties.Llm(KEY, "http://127.0.0.1:" + server.getAddress().getPort() + "/openai", "llama-test", reasoningEffort));
        return new GroqAnswerLlm(AnswerLlmConfig.chatModel(props), "llama-test");
    }

    @Test
    void sendsAnOpenAiCompatibleRequestToTheGroqPathWithTheBearerKey() {
        String reply = client(Duration.ofSeconds(5)).complete("SYSTEM RULES", "Question: q");
        assertThat(reply).isEqualTo("Use a TTL [1].");
        assertThat(paths).containsExactly("/openai/v1/chat/completions");
        assertThat(auth).containsExactly("Bearer " + KEY);
        String body = bodies.getFirst();
        assertThat(body).contains("\"model\":\"llama-test\"").contains("SYSTEM RULES").contains("Question: q")
                .contains("\"role\":\"system\"").contains("\"role\":\"user\"").contains("0.2").contains("600").doesNotContain("reasoning_effort");
    }

    @Test
    void sendsReasoningEffortOnlyWhenConfigured() {
        client(Duration.ofSeconds(5), "low").complete("s", "u");
        assertThat(bodies.getFirst()).contains("\"reasoning_effort\":\"low\"");
    }

    @Test
    void anUncitedReplyIsRetriedExactlyOnceOverTheRealClientWithTheExtraInstruction() {
        replies = List.of("Cache page one for 45 seconds.", "Cache page one for 45 seconds [1].", "never asked for");
        AnswerProperties props = new AnswerProperties(true, 6, 1200, Duration.ofMinutes(10), Duration.ofSeconds(8), false, List.of(),
                new AnswerProperties.RateLimit(10), new AnswerProperties.Breaker(10, 5, 50, Duration.ofSeconds(30)),
                new AnswerProperties.Llm(KEY, "http://127.0.0.1:" + server.getAddress().getPort() + "/openai", "llama-test", ""));
        io.github.resilience4j.circuitbreaker.CircuitBreaker breaker = io.github.resilience4j.circuitbreaker.CircuitBreaker.ofDefaults("wire");
        io.github.resilience4j.timelimiter.TimeLimiter limiter = io.github.resilience4j.timelimiter.TimeLimiter.of("wire",
                io.github.resilience4j.timelimiter.TimeLimiterConfig.custom().timeoutDuration(Duration.ofSeconds(8)).cancelRunningFuture(true).build());
        AnswerLlm model = new ResilientAnswerLlm(new GroqAnswerLlm(AnswerLlmConfig.chatModel(props), "llama-test"), breaker, limiter);
        List<AnswerCandidate> posts = List.of(new AnswerCandidate(1, 101, "Caching", "databases", "ana", java.time.Instant.EPOCH, "Keep page one in Redis for 45 seconds."));

        AnswerGenerator.Result result = new AnswerGenerator(props, new io.micrometer.core.instrument.simple.SimpleMeterRegistry())
                .generate("how long should I cache a feed", posts, model);

        assertThat(result.response().status()).isEqualTo(AnswerStatus.ANSWERED);
        assertThat(result.response().answer()).isEqualTo("Cache page one for 45 seconds [1].");
        assertThat(requests.get()).as("two HTTP requests: the first reply, and exactly one retry").isEqualTo(2);
        assertThat(bodies.get(0)).doesNotContain(AnswerPrompt.RETRY_INSTRUCTION);
        assertThat(bodies.get(1)).contains(AnswerPrompt.RETRY_INSTRUCTION);
        assertThat(auth).containsExactly("Bearer " + KEY, "Bearer " + KEY);
        assertThat(breaker.getMetrics().getNumberOfSuccessfulCalls()).isEqualTo(2);
        assertThat(breaker.getMetrics().getNumberOfFailedCalls()).isZero();
    }

    @Test
    void aReplyThatStaysUncitedOverTheRealClientStopsAfterTwoRequests() {
        replies = List.of("No citations here.");
        AnswerProperties props = new AnswerProperties(true, 6, 1200, Duration.ofMinutes(10), Duration.ofSeconds(8), false, List.of(),
                new AnswerProperties.RateLimit(10), new AnswerProperties.Breaker(10, 5, 50, Duration.ofSeconds(30)),
                new AnswerProperties.Llm(KEY, "http://127.0.0.1:" + server.getAddress().getPort() + "/openai", "llama-test", ""));
        AnswerLlm model = new GroqAnswerLlm(AnswerLlmConfig.chatModel(props), "llama-test");
        List<AnswerCandidate> posts = List.of(new AnswerCandidate(1, 101, "Caching", "databases", "ana", java.time.Instant.EPOCH, "Keep page one in Redis."));

        AnswerGenerator.Result result = new AnswerGenerator(props, new io.micrometer.core.instrument.simple.SimpleMeterRegistry())
                .generate("how long should I cache a feed", posts, model);

        assertThat(result.response().status()).isEqualTo(AnswerStatus.NO_ANSWER);
        assertThat(result.cacheTtl()).isEqualTo(Duration.ofSeconds(30));
        assertThat(requests.get()).isEqualTo(2);
    }

    @Test
    void anHttpErrorFailsOnceWithoutRetriesAndNeverLeaksTheKey() {
        status = 500;
        assertThatThrownBy(() -> client(Duration.ofSeconds(5)).complete("s", "u"))
                .isInstanceOf(AnswerLlm.AnswerLlmException.class)
                .satisfies(e -> {
                    assertThat(e.getMessage()).doesNotContain(KEY);
                    assertThat(String.valueOf(e.getCause())).doesNotContain(KEY);
                });
        assertThat(requests.get()).as("no SDK retry").isEqualTo(1);
    }

    @Test
    void aTooSlowServerEndsAtTheTimeout() {
        delayMillis = 4_000;
        long started = System.nanoTime();
        assertThatThrownBy(() -> client(Duration.ofMillis(500)).complete("s", "u")).isInstanceOf(AnswerLlm.AnswerLlmException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(3));
        assertThat(requests.get()).isEqualTo(1);
    }

    @Test
    void anEmptyReplyIsAFailure() {
        content = "";
        assertThatThrownBy(() -> client(Duration.ofSeconds(5)).complete("s", "u")).isInstanceOf(AnswerLlm.AnswerLlmException.class);
    }

    @Test
    void theBaseUrlGetsV1OnlyOnce() {
        assertThat(AnswerLlmConfig.sdkBaseUrl("https://api.groq.com/openai")).isEqualTo("https://api.groq.com/openai/v1");
        assertThat(AnswerLlmConfig.sdkBaseUrl("https://api.groq.com/openai/")).isEqualTo("https://api.groq.com/openai/v1");
        assertThat(AnswerLlmConfig.sdkBaseUrl("https://api.groq.com/openai/v1")).isEqualTo("https://api.groq.com/openai/v1");
    }
}
