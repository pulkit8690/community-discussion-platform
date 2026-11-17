package com.community.discussion.auth;

import com.community.discussion.support.AbstractAuthTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class UsernameTest extends AbstractAuthTest {

    @Test
    void registrationReturnsTheUsernameAndMeShowsIt() throws Exception {
        String username = uniqueUsername();
        String email = uniqueEmail();

        register(email, username, PASSWORD)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.username").value(username));

        String token = com.jayway.jsonpath.JsonPath.read(body(login(email, PASSWORD).andReturn()), "$.accessToken");
        me(token).andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value(username))
                .andExpect(jsonPath("$.email").value(email));
    }

    @Test
    void aDuplicateUsernameIs409EvenInADifferentCase() throws Exception {
        String username = uniqueUsername();
        register(uniqueEmail(), username, PASSWORD).andExpect(status().isCreated());

        register(uniqueEmail(), username, PASSWORD)
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Username taken"));
        register(uniqueEmail(), username.toUpperCase(), PASSWORD)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Username taken"));
    }

    @ParameterizedTest(name = "username \"{0}\" is a 400")
    @ValueSource(strings = {"", "ab", "aaaaaaaaaaaaaaaaaaaaa", "has space", "bad!char", "dot.name", " lead", "trail ", "é_é_é", "emoji😀name"})
    void invalidUsernamesAre400(String username) throws Exception {
        register(uniqueEmail(), username, PASSWORD)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[?(@.field == 'username')]").isNotEmpty());
    }

    @Test
    void theAllowedCharactersAndBothLengthLimitsAreAccepted() throws Exception {
        register(uniqueEmail(), uniqueUsername().substring(0, 3), PASSWORD).andExpect(status().isCreated()); // 3 characters
        register(uniqueEmail(), "a_b-" + uniqueUsername().substring(0, 16), PASSWORD).andExpect(status().isCreated()); // 20 characters
    }

    @Test
    void aMissingUsernameIs400() throws Exception {
        postJson("/api/auth/register", "{\"email\":\"" + uniqueEmail() + "\",\"password\":\"" + PASSWORD + "\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[?(@.field == 'username')]").isNotEmpty());
    }

    /** No pre-check exists: the unique key decides. Eight registrations of one username (different emails): one 201, seven 409, no 500. */
    @Test
    void concurrentRegistrationsOfOneUsernameGiveOneCreatedAndTheRestConflict() throws Exception {
        String username = uniqueUsername();
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                String email = uniqueEmail();
                results.add(pool.submit(() -> {
                    go.await();
                    return register(email, username, PASSWORD).andReturn().getResponse().getStatus();
                }));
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
    }
}
