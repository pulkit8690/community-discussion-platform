package com.community.discussion.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.containers.GenericContainer;

/**
 * One Redis container per Spring test context, the same image tag as docker-compose.yml. Spring Boot wires
 * spring.data.redis.host/port to it through the service connection, so nothing else needs configuring.
 * Tests that need to take Redis away use {@code RedisFreezer} (docker pause), which keeps the mapped port.
 */
@TestConfiguration(proxyBeanMethods = false)
public class RedisContainerConfig {

    public static final String REDIS_IMAGE = "redis:7.4";

    @Bean
    @ServiceConnection(name = "redis")
    GenericContainer<?> redis() {
        return new GenericContainer<>(REDIS_IMAGE).withExposedPorts(6379);
    }
}
