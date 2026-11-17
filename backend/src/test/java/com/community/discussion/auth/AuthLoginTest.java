package com.community.discussion.auth;

import com.community.discussion.support.AbstractAuthTest;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AuthLoginTest extends AbstractAuthTest {

    @Test
    void loginReturnsABearerTokenWithTheConfiguredLifetime() throws Exception {
        String email = uniqueEmail();
        register(email, PASSWORD).andExpect(status().isCreated());

        login(email, PASSWORD)
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(86_400))
                .andExpect(jsonPath("$.accessToken").value(org.hamcrest.Matchers.matchesPattern("^[\\w-]+\\.[\\w-]+\\.[\\w-]+$")));
    }

    /** sub = user id; iat and exp come from the injected Clock (moved by the test), not from the wall clock. */
    @Test
    void tokenCarriesSubIatAndExpFromTheInjectedClock() throws Exception {
        Instant issuedAt = Instant.parse("2026-03-01T10:15:30Z");
        clock.set(issuedAt);
        Session session = registerAndLogin();

        String[] parts = session.token().split("\\.");
        Map<String, Object> header = JsonPath.parse(decode(parts[0])).json();
        Map<String, Object> claims = JsonPath.parse(decode(parts[1])).json();

        assertThat(header).containsEntry("alg", "HS256").containsEntry("typ", "JWT");
        assertThat(claims.get("sub")).isEqualTo(Long.toString(session.id()));
        assertThat(((Number) claims.get("iat")).longValue()).isEqualTo(issuedAt.getEpochSecond());
        assertThat(((Number) claims.get("exp")).longValue()).isEqualTo(issuedAt.getEpochSecond() + 86_400);
        // nothing else rides along in the token
        assertThat(new TreeSet<>(claims.keySet())).containsExactly("exp", "iat", "sub");
    }

    @Test
    void loginIgnoresEmailCaseAndSurroundingWhitespace() throws Exception {
        String email = uniqueEmail();
        register(email, PASSWORD).andExpect(status().isCreated());

        login("  " + email.toUpperCase() + "  ", PASSWORD).andExpect(status().isOk());
    }

    @Test
    void passwordMatchingIsCaseSensitive() throws Exception {
        String email = uniqueEmail();
        register(email, PASSWORD).andExpect(status().isCreated());

        login(email, PASSWORD.toUpperCase()).andExpect(status().isUnauthorized());
    }

    /** No user enumeration: an unknown email and a wrong password produce the exact same response. */
    @Test
    void wrongPasswordAndUnknownEmailAreIndistinguishable() throws Exception {
        String known = uniqueEmail();
        register(known, PASSWORD).andExpect(status().isCreated());

        MvcResult wrongPassword = login(known, "definitely the wrong one").andReturn();
        MvcResult unknownEmail = login(uniqueEmail(), "definitely the wrong one").andReturn();

        assertThat(wrongPassword.getResponse().getStatus()).isEqualTo(401);
        assertThat(unknownEmail.getResponse().getStatus()).isEqualTo(401);
        assertThat(body(unknownEmail)).isEqualTo(body(wrongPassword));
        assertThat(unknownEmail.getResponse().getContentType()).isEqualTo(wrongPassword.getResponse().getContentType());
        assertThat(unknownEmail.getResponse().getHeaderNames()).isEqualTo(wrongPassword.getResponse().getHeaderNames());

        assertThat(JsonPath.<String>read(body(wrongPassword), "$.title")).isEqualTo("Authentication failed");
        assertThat(JsonPath.<String>read(body(wrongPassword), "$.detail")).isEqualTo("Invalid email or password.");
        assertThat(JsonPath.<String>read(body(wrongPassword), "$.detail")).doesNotContain(known);
    }

    @Test
    void passwordOver72BytesOnLoginIs400RegardlessOfWhetherTheAccountExists() throws Exception {
        String known = uniqueEmail();
        register(known, PASSWORD).andExpect(status().isCreated());
        String tooLong = "a".repeat(73);

        MvcResult forKnown = login(known, tooLong).andReturn();
        MvcResult forUnknown = login(uniqueEmail(), tooLong).andReturn();

        assertThat(forKnown.getResponse().getStatus()).isEqualTo(400);
        assertThat(forUnknown.getResponse().getStatus()).isEqualTo(400);
        assertThat(JsonPath.<String>read(body(forKnown), "$.title")).isEqualTo("Invalid request");
        assertThat(JsonPath.<String>read(body(forUnknown), "$.title")).isEqualTo("Invalid request");
    }

    @Test
    void missingFieldsAre400() throws Exception {
        postJson("/api/auth/login", "{}").andExpect(status().isBadRequest());
        postJson("/api/auth/login", "{\"email\":\"" + uniqueEmail() + "\"}").andExpect(status().isBadRequest());
        postJson("/api/auth/login", "{\"password\":\"" + PASSWORD + "\"}").andExpect(status().isBadRequest());
    }

    private static String decode(String base64Url) {
        return new String(Base64.getUrlDecoder().decode(base64Url), StandardCharsets.UTF_8);
    }
}
