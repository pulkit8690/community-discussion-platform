package com.community.discussion.auth;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/** The app must refuse to start without a JWT secret of at least 32 bytes (256 bits). */
class JwtSecretValidationTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(JwtProperties.class)
    static class Config {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Config.class);

    @Test
    void aMissingSecretFailsStartup() {
        runner.run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("at least 32 bytes");
        });
    }

    @Test
    void anEmptySecretFailsStartup() {
        // this is what the unset JWT_SECRET placeholder (${JWT_SECRET:}) resolves to
        runner.withPropertyValues("app.jwt.secret=").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("at least 32 bytes");
        });
    }

    @Test
    void a31ByteSecretFailsStartup() {
        runner.withPropertyValues("app.jwt.secret=" + "a".repeat(31)).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("at least 32 bytes");
        });
    }

    @Test
    void a32ByteSecretIsAccepted() {
        runner.withPropertyValues("app.jwt.secret=" + "a".repeat(32)).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(JwtProperties.class).ttl()).isEqualTo(Duration.ofHours(24));
        });
    }

    /** The minimum is in bytes: 16 two-byte characters are 32 bytes, 15 are only 30. */
    @Test
    void theMinimumCountsBytesNotCharacters() {
        runner.withPropertyValues("app.jwt.secret=" + "é".repeat(16)).run(context -> assertThat(context).hasNotFailed());
        runner.withPropertyValues("app.jwt.secret=" + "é".repeat(15)).run(context -> assertThat(context).hasFailed());
    }

    @Test
    void aNonPositiveLifetimeFailsStartup() {
        runner.withPropertyValues("app.jwt.secret=" + "a".repeat(32), "app.jwt.ttl=0s").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("positive duration");
        });
    }
}
