package com.community.discussion.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.mysql.MySQLContainer;

/**
 * One MySQL container per Spring test context (contexts are cached, so effectively one per run).
 * The image tag is the same one docker-compose.yml uses.
 */
@TestConfiguration(proxyBeanMethods = false)
public class MySqlContainerConfig {

    public static final String MYSQL_IMAGE = "mysql:8.4";

    @Bean
    @ServiceConnection
    MySQLContainer mysql() {
        return new MySQLContainer(MYSQL_IMAGE);
    }
}
