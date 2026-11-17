package com.community.discussion.support;

import com.jayway.jsonpath.JsonPath;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Helpers for tests that talk to the auth endpoints through MockMvc. */
public abstract class AbstractAuthTest extends AbstractIntegrationTest {

    protected static final String PASSWORD = "correct horse battery";

    public record Session(long id, String email, String token) {
    }

    protected static String uniqueEmail() {
        return "user-" + UUID.randomUUID() + "@example.com";
    }

    protected ResultActions register(String email, String password) throws Exception {
        return postJson("/api/auth/register", json(email, password));
    }

    protected ResultActions login(String email, String password) throws Exception {
        return postJson("/api/auth/login", json(email, password));
    }

    protected ResultActions postJson(String path, String body) throws Exception {
        return mvc.perform(post(path)
                .contentType(MediaType.APPLICATION_JSON)
                .characterEncoding(StandardCharsets.UTF_8)
                .content(body.getBytes(StandardCharsets.UTF_8)));
    }

    protected ResultActions me(String token) throws Exception {
        return mvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }

    /** Registers a fresh user and logs in; returns the id, the email and the access token. */
    protected Session registerAndLogin() throws Exception {
        String email = uniqueEmail();
        String registered = body(register(email, PASSWORD).andReturn());
        long id = ((Number) JsonPath.read(registered, "$.id")).longValue();
        String token = JsonPath.read(body(login(email, PASSWORD).andReturn()), "$.accessToken");
        return new Session(id, email, token);
    }

    protected static String json(String email, String password) {
        return "{\"email\":" + quote(email) + ",\"password\":" + quote(password) + "}";
    }

    protected static String quote(String value) {
        if (value == null) {
            return "null";
        }
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    protected static String body(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}
