package com.community.discussion.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.mysql.MySQLContainer;

/**
 * One MySQL container per Spring test context (contexts are cached, so effectively one per run).
 * The image tag is the same one docker-compose.yml uses.
 *
 * The server's default time zone is deliberately NOT UTC (+05:30). The app must force UTC on every
 * connection with the same two URL parameters application.yml uses; if it ever stops doing that,
 * SchemaMigrationTest.sessionTimeZoneIsForcedToUtcEvenWhenTheServerIsNot fails.
 * Verified against Connector/J 9.7.0: connectionTimeZone alone does NOT change the session time zone;
 * forceConnectionTimeZoneToSession=true is required as well.
 */
@TestConfiguration(proxyBeanMethods = false)
public class MySqlContainerConfig {

    public static final String MYSQL_IMAGE = "mysql:8.4";

    @Bean
    @ServiceConnection
    MySQLContainer mysql() {
        return new MySQLContainer(MYSQL_IMAGE)
                .withCommand(
                        "--character-set-server=utf8mb4",
                        "--collation-server=utf8mb4_0900_ai_ci",
                        "--default-time-zone=+05:30")
                .withUrlParam("connectionTimeZone", "UTC")
                .withUrlParam("forceConnectionTimeZoneToSession", "true");
    }
}
