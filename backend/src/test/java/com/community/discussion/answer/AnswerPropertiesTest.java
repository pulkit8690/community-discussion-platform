package com.community.discussion.answer;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/** The feature is off by default, needs no key to bind, and rejects a nonsense post count. */
class AnswerPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(AnswerConfig.class);

    @Test
    void defaultsAreOffAndKeyless() {
        runner.run(context -> {
            AnswerProperties p = context.getBean(AnswerProperties.class);
            assertThat(p.enabled()).isFalse();
            assertThat(p.maxPosts()).isEqualTo(6);
            assertThat(p.cacheTtl()).isEqualTo(Duration.ofMinutes(10));
            assertThat(p.timeout()).isEqualTo(Duration.ofSeconds(8));
            assertThat(p.rateLimit().perMinute()).isEqualTo(10);
            assertThat(p.trustForwardedFor()).isFalse();
            assertThat(p.trustedProxies()).isEmpty();
            assertThat(p.llm().apiKey()).isEmpty();
            assertThat(p.llm().baseUrl()).isEqualTo("https://api.groq.com/openai");
            assertThat(p.llm().configured()).isFalse();
        });
    }

    @Test
    void bindsTheEnvironmentStyleKeys() {
        runner.withPropertyValues("answer.enabled=true", "answer.llm.api-key=k", "answer.llm.model=m",
                "answer.trust-forwarded-for=true", "answer.trusted-proxies=10.0.0.0/8,172.18.0.5", "answer.timeout=3s",
                "answer.max-posts=8").run(context -> {
            AnswerProperties p = context.getBean(AnswerProperties.class);
            assertThat(p.enabled()).isTrue();
            assertThat(p.llm().configured()).isTrue();
            assertThat(p.trustForwardedFor()).isTrue();
            assertThat(p.trustedProxies()).containsExactly("10.0.0.0/8", "172.18.0.5");
            assertThat(p.timeout()).isEqualTo(Duration.ofSeconds(3));
            assertThat(p.maxPosts()).isEqualTo(8);
        });
    }

    @Test
    void aBlankModelMeansNotConfigured() {
        runner.withPropertyValues("answer.llm.api-key=k").run(context ->
                assertThat(context.getBean(AnswerProperties.class).llm().configured()).isFalse());
    }

    @Test
    void rejectsMaxPostsOutsideOneToEight() {
        runner.withPropertyValues("answer.max-posts=9").run(context -> assertThat(context).hasFailed());
        runner.withPropertyValues("answer.max-posts=0").run(context -> assertThat(context).hasFailed());
    }
}
