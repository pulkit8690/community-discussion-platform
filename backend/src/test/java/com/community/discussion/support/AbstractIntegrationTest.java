package com.community.discussion.support;

import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Base class for tests that need the full app against a real MySQL and Redis (Testcontainers).
 * Every subclass shares one cached Spring context (and so one MySQL and one Redis container).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "app.jwt.secret=" + AbstractIntegrationTest.TEST_JWT_SECRET)
@AutoConfigureMockMvc
@Import({MySqlContainerConfig.class, RedisContainerConfig.class, TestClockConfig.class})
public abstract class AbstractIntegrationTest {

    /** A test-only secret (44 bytes). The real one always comes from the JWT_SECRET environment variable. */
    public static final String TEST_JWT_SECRET = "test-only-secret-0123456789-abcdefghijklmnop";

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected MutableClock clock;

    @AfterEach
    void resetClock() {
        clock.reset();
    }
}
