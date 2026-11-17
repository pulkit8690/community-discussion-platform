package com.boot4.compat;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Testcontainers 2.x (Boot-managed) MySQL + Flyway migration.
 * Also proves the unique key the vote design relies on.
 */
@Testcontainers
public class TestcontainersMySqlTest {

    @Container
    static final MySQLContainer mysql = new MySQLContainer("mysql:8.0");

    @Test
    void flywayMigratesAndUniqueVoteKeyHolds() throws Exception {
        Flyway flyway = Flyway.configure()
                .dataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword())
                .load();
        assertEquals(1, flyway.migrate().migrationsExecuted);

        try (Connection c = DriverManager.getConnection(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
             Statement s = c.createStatement()) {
            s.execute("INSERT INTO smoke_votes (user_id, target_id, value) VALUES (1, 1, 1)");
            assertThrows(SQLException.class,
                    () -> s.execute("INSERT INTO smoke_votes (user_id, target_id, value) VALUES (1, 1, -1)"));
            try (ResultSet rs = s.executeQuery("SELECT COUNT(*) FROM smoke_votes")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1));
            }
        }
    }
}
