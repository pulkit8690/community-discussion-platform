package com.boot4.compat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClient;
import org.springframework.http.ResponseEntity;

import static org.junit.jupiter.api.Assertions.*;

/**
 * springdoc-openapi starter Boot 4 test.
 * Uses RestClient (modern replacement for TestRestTemplate in Spring Framework 7 / Boot 4).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.ai.model.embedding=none",
        "spring.ai.vectorstore.type=none"
})
public class SpringdocTest {

    @LocalServerPort
    private int port;

    private final RestClient restClient = RestClient.create();

    @Test
    void openApiDocsEndpointAccessible() {
        ResponseEntity<String> response = restClient.get()
                .uri("http://localhost:" + port + "/v3/api-docs")
                .retrieve()
                .toEntity(String.class);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());
        assertTrue(response.getBody().contains("openapi"));
    }

    @Test
    void swaggerUiEndpointAccessible() {
        ResponseEntity<String> response = restClient.get()
                .uri("http://localhost:" + port + "/swagger-ui/index.html")
                .retrieve()
                .toEntity(String.class);

        assertEquals(HttpStatus.OK, response.getStatusCode());
    }
}