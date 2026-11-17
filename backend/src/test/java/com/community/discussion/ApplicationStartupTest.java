package com.community.discussion;

import com.community.discussion.support.AbstractIntegrationTest;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

/** Checkpoint 1: the app boots against a real MySQL 8.4 with Flyway and JPA validation on. */
class ApplicationStartupTest extends AbstractIntegrationTest {

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Flyway flyway;

    @Autowired
    private Clock clock;

    @LocalServerPort
    private int port;

    @Test
    void connectsToMySql84() {
        String version = jdbc.sql("SELECT VERSION()").query(String.class).single();
        assertThat(version).startsWith("8.4");
    }

    @Test
    void flywayRunsWithNothingPending() {
        assertThat(flyway.info().pending()).isEmpty();
    }

    @Test
    void timeIsUtc() {
        assertThat(clock.getZone()).isEqualTo(ZoneOffset.UTC);
        assertThat(java.time.ZoneId.systemDefault().getId()).isEqualTo("UTC");
    }

    @Test
    void actuatorHealthIsUp() {
        String body = RestClient.create()
                .get()
                .uri("http://localhost:" + port + "/actuator/health")
                .retrieve()
                .body(String.class);
        assertThat(body).contains("\"status\":\"UP\"");
    }
}
