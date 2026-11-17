package com.community.discussion.community;

import com.community.discussion.support.AbstractContentTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Creating and deleting communities. Everything a test creates is removed afterwards (the seeded five must stay the only others). */
class CommunityLifecycleTest extends AbstractContentTest {

    private final List<String> created = new ArrayList<>();

    private String newSlug() {
        String slug = "t_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        created.add(slug);
        return slug;
    }

    @AfterEach
    void removeWhatThisTestCreated() {
        for (String slug : created) {
            jdbc.sql("DELETE FROM comments WHERE post_id IN (SELECT id FROM posts WHERE community_id = "
                    + "(SELECT id FROM communities WHERE slug = :s))").param("s", slug).update();
            jdbc.sql("DELETE FROM posts WHERE community_id = (SELECT id FROM communities WHERE slug = :s)").param("s", slug).update();
            jdbc.sql("DELETE FROM community_members WHERE community_id = (SELECT id FROM communities WHERE slug = :s)").param("s", slug).update();
            jdbc.sql("DELETE FROM communities WHERE slug = :s").param("s", slug).update();
        }
    }

    private String communityJson(String slug, String name, String description) {
        return "{\"slug\":" + quote(slug) + ",\"name\":" + quote(name) + ",\"description\":" + quote(description) + "}";
    }

    private org.springframework.test.web.servlet.ResultActions deleteCommunity(String token, String slug) throws Exception {
        var request = delete("/api/communities/" + slug);
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return mvc.perform(request);
    }

    @Test
    void createsACommunityOwnedByTheCaller() throws Exception {
        Session owner = registerAndLogin();
        String slug = newSlug();

        postAs(owner.token(), "/api/communities", communityJson(slug, "  My Place  ", "About my place"))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.slug").value(slug))
                .andExpect(jsonPath("$.name").value("My Place"))
                .andExpect(jsonPath("$.description").value("About my place"))
                .andExpect(jsonPath("$.ownerId").value(owner.id()))
                .andExpect(jsonPath("$.ownerName").value(owner.username()));

        // it is listed, with its owner, and the seeded ones have none
        mvc.perform(get("/api/communities"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.slug == '" + slug + "')].ownerName").value(hasItem(owner.username())))
                .andExpect(jsonPath("$[?(@.slug == 'java')].ownerId").value(hasItem(org.hamcrest.Matchers.nullValue())));
        // and a post can be made in it
        createPostIn(slug, owner, "First post", "hello");
    }

    @Test
    void creatingNeedsAToken() throws Exception {
        postAs(null, "/api/communities", communityJson(newSlug(), "x", "")).andExpect(status().isUnauthorized());
    }

    @ParameterizedTest(name = "slug \"{0}\" is a 400")
    @ValueSource(strings = {"ab", "abcdefghijklmnopqrstuv", "Has_Upper", "has-dash", "has space", "dot.dot", "", "café_x"})
    void invalidSlugsAre400(String slug) throws Exception {
        Session owner = registerAndLogin();
        postAs(owner.token(), "/api/communities", communityJson(slug, "Name", ""))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errors[?(@.field == 'slug')]").isNotEmpty());
    }

    @ParameterizedTest(name = "reserved slug \"{0}\" is a 400")
    @ValueSource(strings = {"all", "popular", "home", "new", "create", "submit", "search", "login", "register"})
    void reservedSlugsAre400(String slug) throws Exception {
        Session owner = registerAndLogin();
        postAs(owner.token(), "/api/communities", communityJson(slug, "Name", ""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[?(@.field == 'slug')].message").value(hasItem("is reserved")));
    }

    @Test
    void nameAndDescriptionLimitsAreEnforced() throws Exception {
        Session owner = registerAndLogin();
        postAs(owner.token(), "/api/communities", communityJson(newSlug(), "n".repeat(50), "d".repeat(500))).andExpect(status().isCreated());
        postAs(owner.token(), "/api/communities", communityJson(newSlug(), "n".repeat(51), "")).andExpect(status().isBadRequest());
        postAs(owner.token(), "/api/communities", communityJson(newSlug(), "name", "d".repeat(501))).andExpect(status().isBadRequest());
        postAs(owner.token(), "/api/communities", communityJson(newSlug(), "   ", "")).andExpect(status().isBadRequest());
    }

    @Test
    void aDuplicateSlugIs409AndSoIsASeededSlug() throws Exception {
        Session owner = registerAndLogin();
        String slug = newSlug();
        postAs(owner.token(), "/api/communities", communityJson(slug, "One", "")).andExpect(status().isCreated());

        postAs(owner.token(), "/api/communities", communityJson(slug, "Two", ""))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Slug taken"));
        postAs(owner.token(), "/api/communities", communityJson("java", "Mine", "")).andExpect(status().isConflict());
    }

    /** No pre-check: the unique key decides. Eight creates of one slug: one 201, seven 409, never a 500. */
    @Test
    void concurrentCreatesOfOneSlugGiveOneCreatedAndTheRestConflict() throws Exception {
        String slug = newSlug();
        List<Session> users = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            users.add(registerAndLogin());
        }
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (Session user : users) {
                results.add(pool.submit(() -> {
                    go.await();
                    return postAs(user.token(), "/api/communities", communityJson(slug, "Race", "")).andReturn().getResponse().getStatus();
                }));
            }
            go.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> f : results) {
                statuses.add(f.get());
            }
            assertThat(statuses).filteredOn(s -> s == 201).hasSize(1);
            assertThat(statuses).filteredOn(s -> s == 409).hasSize(7);
            assertThat(statuses).noneMatch(s -> s >= 500);
        } finally {
            pool.shutdownNow();
        }
        assertThat(count("SELECT COUNT(*) FROM communities WHERE slug = '" + slug + "'")).isEqualTo(1);
    }

    @Test
    void getOneCommunityIsPublicAndUnknownOrDeletedIs404() throws Exception {
        Session owner = registerAndLogin();
        String slug = newSlug();
        postAs(owner.token(), "/api/communities", communityJson(slug, "Single", "About it")).andExpect(status().isCreated());

        mvc.perform(get("/api/communities/" + slug)) // no token
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.slug").value(slug))
                .andExpect(jsonPath("$.name").value("Single"))
                .andExpect(jsonPath("$.description").value("About it"))
                .andExpect(jsonPath("$.ownerId").value(owner.id()))
                .andExpect(jsonPath("$.ownerName").value(owner.username()))
                .andExpect(jsonPath("$.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.id").isNumber());
        mvc.perform(get("/api/communities/java")).andExpect(status().isOk()).andExpect(jsonPath("$.ownerId").value(org.hamcrest.Matchers.nullValue()));
        mvc.perform(get("/api/communities/no_such_one")).andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        deleteCommunity(owner.token(), slug).andExpect(status().isNoContent());
        mvc.perform(get("/api/communities/" + slug)).andExpect(status().isNotFound());
    }

    // ---- delete -------------------------------------------------------------------------------

    @Test
    void deleteIsOwnerOnly() throws Exception {
        Session owner = registerAndLogin();
        Session other = registerAndLogin();
        String slug = newSlug();
        postAs(owner.token(), "/api/communities", communityJson(slug, "Mine", "")).andExpect(status().isCreated());

        deleteCommunity(null, slug).andExpect(status().isUnauthorized());
        deleteCommunity(other.token(), slug).andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        deleteCommunity(owner.token(), "no_such_community").andExpect(status().isNotFound());
        assertThat(count("SELECT COUNT(*) FROM communities WHERE slug = '" + slug + "' AND deleted_at IS NULL")).isEqualTo(1);

        deleteCommunity(owner.token(), slug).andExpect(status().isNoContent());
        deleteCommunity(owner.token(), slug).andExpect(status().isNotFound()); // already deleted
    }

    @Test
    void aSeededCommunityCannotBeDeletedByAnyone() throws Exception {
        Session someone = registerAndLogin();
        deleteCommunity(someone.token(), "java").andExpect(status().isForbidden());
        assertThat(count("SELECT COUNT(*) FROM communities WHERE slug = 'java' AND deleted_at IS NULL")).isEqualTo(1);
    }

    @Test
    void aDeletedCommunityIs404ForItsFeedAndThreadsLeavesTheListAndKeepsItsSlugReserved() throws Exception {
        Session owner = registerAndLogin();
        String slug = newSlug();
        postAs(owner.token(), "/api/communities", communityJson(slug, "Doomed", "")).andExpect(status().isCreated());
        long postId = createPostIn(slug, owner, "A post", "body");
        long commentId = addComment(owner, postId, "a comment");
        mvc.perform(get("/api/communities/" + slug + "/feed")).andExpect(status().isOk()); // primes the cache

        deleteCommunity(owner.token(), slug).andExpect(status().isNoContent());

        mvc.perform(get("/api/communities/" + slug + "/feed")).andExpect(status().isNotFound());
        getPost(postId).andExpect(status().isNotFound());
        mvc.perform(get("/api/communities")).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].slug").value(not(hasItem(slug))));
        // nothing more can be done inside it
        postAs(owner.token(), "/api/communities/" + slug + "/posts", postBody("t", "b")).andExpect(status().isNotFound());
        postAs(owner.token(), "/api/posts/" + postId + "/comments", commentBody("late")).andExpect(status().isNotFound());
        postAs(owner.token(), "/api/comments/" + commentId + "/replies", commentBody("late")).andExpect(status().isNotFound());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/posts/" + postId + "/vote")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + owner.token()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":1}"))
                .andExpect(status().isNotFound());
        // the slug stays reserved: re-creating it is a 409 (documented)
        postAs(owner.token(), "/api/communities", communityJson(slug, "Again", ""))
                .andExpect(status().isConflict());
    }
}
