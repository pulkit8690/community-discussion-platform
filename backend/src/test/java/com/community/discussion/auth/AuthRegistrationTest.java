package com.community.discussion.auth;

import com.community.discussion.support.AbstractAuthTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AuthRegistrationTest extends AbstractAuthTest {

    @Autowired
    private JdbcClient jdbc;

    @Test
    void registersANewUserAndStoresCreatedAtInUtc() throws Exception {
        clock.set(Instant.parse("2026-03-01T10:15:30.123Z"));
        String email = uniqueEmail();

        register(email, PASSWORD)
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.createdAt").value("2026-03-01T10:15:30.123Z"));

        // The database holds the same instant as a UTC DATETIME(3), even though the test MySQL server runs at +05:30.
        LocalDateTime stored = jdbc.sql("SELECT created_at FROM users WHERE email = :e").param("e", email)
                .query(LocalDateTime.class).single();
        assertThat(stored).isEqualTo(LocalDateTime.of(2026, 3, 1, 10, 15, 30, 123_000_000));
    }

    /** Real (non-fixed) time: what registration returns must equal what /api/me later reads back from the database. */
    @Test
    void createdAtInTheRegisterResponseEqualsWhatIsStoredAndReturnedLater() throws Exception {
        String email = uniqueEmail();
        String registered = body(register(email, PASSWORD).andReturn());
        String loginBody = body(login(email, PASSWORD).andReturn());
        String token = com.jayway.jsonpath.JsonPath.read(loginBody, "$.accessToken");
        String fromRegister = com.jayway.jsonpath.JsonPath.read(registered, "$.createdAt");
        String fromMe = com.jayway.jsonpath.JsonPath.read(body(me(token).andReturn()), "$.createdAt");

        assertThat(fromRegister).isEqualTo(fromMe);
        assertThat(Instant.parse(fromRegister).getNano() % 1_000_000).isZero();
    }

    @Test
    void emailIsTrimmedAndLowercasedBeforeStoring() throws Exception {
        String unique = uniqueEmail();
        String messy = "  " + unique.toUpperCase() + "  ";

        register(messy, PASSWORD)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value(unique));

        assertThat(jdbc.sql("SELECT COUNT(*) FROM users WHERE email = :e").param("e", unique)
                .query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void passwordIsStoredAsABcryptHash() throws Exception {
        String email = uniqueEmail();
        register(email, PASSWORD).andExpect(status().isCreated());

        String hash = jdbc.sql("SELECT password_hash FROM users WHERE email = :e").param("e", email)
                .query(String.class).single();
        assertThat(hash).matches("^\\$2[aby]\\$10\\$.{53}$");
        assertThat(new BCryptPasswordEncoder().matches(PASSWORD, hash)).isTrue();
        assertThat(hash).doesNotContain(PASSWORD);
    }

    @Test
    void duplicateEmailIs409AsAProblemDetail() throws Exception {
        String email = uniqueEmail();
        register(email, PASSWORD).andExpect(status().isCreated());

        register(email, "another password")
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.title").value("Email already registered"))
                .andExpect(jsonPath("$.detail").value("An account with this email already exists."));
    }

    @Test
    void duplicateEmailWithDifferentCaseAndWhitespaceIs409() throws Exception {
        String email = uniqueEmail();
        register(email, PASSWORD).andExpect(status().isCreated());

        register("  " + email.toUpperCase() + " ", PASSWORD)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Email already registered"));
    }

    /** The race: no pre-check exists, so the unique key decides. Exactly one wins, the rest get 409, nothing is a 500. */
    @Test
    void concurrentRegistrationsOfOneEmailGiveOneCreatedAndTheRestConflict() throws Exception {
        String email = uniqueEmail();
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                Callable<Integer> task = () -> {
                    go.await();
                    return register(email, PASSWORD).andReturn().getResponse().getStatus();
                };
                results.add(pool.submit(task));
            }
            go.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> f : results) {
                statuses.add(f.get());
            }
            assertThat(statuses).filteredOn(s -> s == 201).hasSize(1);
            assertThat(statuses).filteredOn(s -> s == 409).hasSize(threads - 1);
            assertThat(statuses).noneMatch(s -> s >= 500);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.sql("SELECT COUNT(*) FROM users WHERE email = :e").param("e", email)
                .query(Integer.class).single()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "not-an-email", "a@b", "@example.com", "a b@example.com", "a@@example.com"})
    void invalidEmailsAre400(String email) throws Exception {
        register(email, PASSWORD)
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Invalid request"))
                .andExpect(jsonPath("$.errors[?(@.field == 'email')]").isNotEmpty());
    }

    @Test
    void missingEmailOrPasswordIs400() throws Exception {
        postJson("/api/auth/register", "{\"password\":\"" + PASSWORD + "\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[?(@.field == 'email')]").isNotEmpty());
        postJson("/api/auth/register", "{\"email\":\"" + uniqueEmail() + "\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[?(@.field == 'password')]").isNotEmpty());
    }

    @Test
    void emailLongerThan255CharactersIs400() throws Exception {
        String tooLong = "a".repeat(250) + "@example.com";
        register(tooLong, PASSWORD).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[?(@.field == 'email')]").isNotEmpty());
    }

    @Test
    void passwordShorterThan8CharactersIs400AndExactly8IsAccepted() throws Exception {
        register(uniqueEmail(), "1234567")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[?(@.field == 'password')]").isNotEmpty());
        register(uniqueEmail(), "12345678").andExpect(status().isCreated());
    }

    @Test
    void passwordOver72BytesIs400AndExactly72BytesIsAccepted() throws Exception {
        // 73 ASCII characters = 73 bytes: BCrypt would silently drop the last one, so it is rejected
        register(uniqueEmail(), "a".repeat(73))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errors[?(@.field == 'password')].message").value(hasSize(1)))
                .andExpect(jsonPath("$.errors[0].message").value(containsString("72 bytes")));
        register(uniqueEmail(), "a".repeat(72)).andExpect(status().isCreated());
    }

    /** The limit is bytes, not characters: 37 two-byte characters is only 37 characters but 74 bytes. */
    @Test
    void theLimitCountsUtf8BytesNotCharacters() throws Exception {
        register(uniqueEmail(), "é".repeat(37)).andExpect(status().isBadRequest());
        register(uniqueEmail(), "é".repeat(36)).andExpect(status().isCreated()); // 72 bytes
    }

    @Test
    void malformedJsonIs400AsAProblemDetail() throws Exception {
        postJson("/api/auth/register", "{ this is not json")
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void registrationNeedsNoCsrfTokenBecauseTheApiIsStateless() throws Exception {
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(registerJson(uniqueEmail(), uniqueUsername(), PASSWORD)))
                .andExpect(status().isCreated());
    }

    @Test
    void noResponseEverContainsPasswordMaterial() throws Exception {
        String email = uniqueEmail();
        String secret = "s3cret-Pa55word-value";
        List<MvcResult> responses = new ArrayList<>();
        responses.add(register(email, secret).andReturn());              // 201
        responses.add(register(email, secret).andReturn());              // 409
        responses.add(register("not-an-email", secret).andReturn());     // 400
        responses.add(login(email, secret).andReturn());                 // 200
        responses.add(login(email, "wrong password").andReturn());       // 401
        responses.add(login("nobody@example.com", secret).andReturn());  // 401

        for (MvcResult r : responses) {
            String raw = body(r);
            assertThat(raw).as("status %s body %s", r.getResponse().getStatus(), raw)
                    .doesNotContain(secret)
                    .doesNotContain("$2a$").doesNotContain("$2b$").doesNotContain("$2y$")
                    .doesNotContainIgnoringCase("hash");
        }
        // the success responses carry no password field at all
        assertThat(body(responses.get(0))).doesNotContainIgnoringCase("password");
        assertThat(body(responses.get(3))).doesNotContainIgnoringCase("password");
    }
}
