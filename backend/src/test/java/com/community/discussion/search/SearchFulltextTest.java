package com.community.discussion.search;

import com.community.discussion.support.AbstractContentTest;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The default context has indexing OFF (no Qdrant, no model), so search is the keyword path only: this covers the
 * contract of GET /api/search that does not depend on vectors (validation, visibility, the bound parameter) and the
 * "indexing disabled -> fulltext" rule. It also proves the reindex endpoint does not exist without an ADMIN_KEY.
 */
class SearchFulltextTest extends AbstractContentTest {

    @Autowired
    private MeterRegistry meters;

    private static String token() {
        return "tok" + UUID.randomUUID().toString().replace("-", "").substring(0, 14);
    }

    @Test
    void indexingOffServesTheKeywordFallbackAndSaysSoWithoutAToken() throws Exception {
        Session author = registerAndLogin();
        String token = token();
        long id = createPost(author, "Quokka " + token, "A long thread about a small animal. " + "x".repeat(300));
        addComment(author, id, "first");
        double before = meters.counter("search_served", "path", "fulltext").count();

        mvc.perform(get("/api/search").param("q", token)) // public: no Authorization header
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.servedBy").value("fulltext"))
                .andExpect(jsonPath("$.results", hasSize(1)))
                .andExpect(jsonPath("$.results[0].id").value(id))
                .andExpect(jsonPath("$.results[0].title").value("Quokka " + token))
                .andExpect(jsonPath("$.results[0].communitySlug").value("java"))
                .andExpect(jsonPath("$.results[0].authorName").value(author.username()))
                .andExpect(jsonPath("$.results[0].score").value(0))
                .andExpect(jsonPath("$.results[0].commentCount").value(1))
                .andExpect(jsonPath("$.results[0].createdAt").isNotEmpty())
                .andExpect(jsonPath("$.results[0].bodyPreview").value(org.hamcrest.Matchers.hasLength(200)));

        assertThat(meters.counter("search_served", "path", "fulltext").count()).isEqualTo(before + 1);
    }

    @Test
    void neverReturnsADeletedPostOrAPostInADeletedCommunity() throws Exception {
        Session author = registerAndLogin();
        String token = token();
        long live = createPost(author, "Live " + token, "body");
        long deleted = createPost(author, "Deleted " + token, "body");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/posts/" + deleted)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + author.token())).andExpect(status().isNoContent());
        String slug = "s_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        postAs(author.token(), "/api/communities", "{\"slug\":\"" + slug + "\",\"name\":\"Gone soon\"}").andExpect(status().isCreated());
        long inGone = createPostIn(slug, author, "In gone " + token, "body");

        mvc.perform(get("/api/search").param("q", token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.results", hasSize(2)));

        jdbc.sql("UPDATE communities SET deleted_at = UTC_TIMESTAMP(3) WHERE slug = :s").param("s", slug).update();
        mvc.perform(get("/api/search").param("q", token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.results", hasSize(1)))
                .andExpect(jsonPath("$.results[0].id").value(live));
        assertThat(inGone).isNotEqualTo(live);
    }

    @ParameterizedTest(name = "q={0} is a 400")
    @ValueSource(strings = {"", " ", "a", "  a  "})
    void aTooShortQueryIs400(String q) throws Exception {
        mvc.perform(get("/api/search").param("q", q)).andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errors[0].field").value("q"));
    }

    @Test
    void aMissingOrTooLongQueryIs400AndTheBoundariesAreAccepted() throws Exception {
        mvc.perform(get("/api/search")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("q"));
        mvc.perform(get("/api/search").param("q", "x".repeat(201))).andExpect(status().isBadRequest());
        mvc.perform(get("/api/search").param("q", "x".repeat(200))).andExpect(status().isOk());
        mvc.perform(get("/api/search").param("q", "ab")).andExpect(status().isOk());
    }

    /** The query is a bound parameter in natural-language mode: boolean operators and SQL are just words. */
    @ParameterizedTest
    @ValueSource(strings = {"+must -not *wild \"phrase\" (group) @dist", "'; DROP TABLE posts; --", "\\ \" ' % _"})
    void operatorsAndSqlInTheQueryAreInertText(String q) throws Exception {
        mvc.perform(get("/api/search").param("q", q)).andExpect(status().isOk()).andExpect(jsonPath("$.servedBy").value("fulltext"));
        assertThat(count("SELECT COUNT(*) FROM posts")).isNotNegative(); // the table is still there
    }

    @Test
    void theResponseNeverContainsAnEmail() throws Exception {
        Session author = registerAndLogin();
        String token = token();
        createPost(author, "Mail " + token, "body");
        String json = mvc.perform(get("/api/search").param("q", token)).andReturn().getResponse().getContentAsString();
        assertThat(json).contains(token).doesNotContain("@").doesNotContain(author.email());
    }

    // ---- the reindex endpoint is off without an ADMIN_KEY ------------------------------------------

    @Test
    void reindexAnswers404WhenNoAdminKeyIsConfiguredEvenWithAKeyOrAToken() throws Exception {
        Session user = registerAndLogin();
        mvc.perform(post("/api/admin/reindex")).andExpect(status().isNotFound());
        mvc.perform(post("/api/admin/reindex").header("X-Admin-Key", "anything")).andExpect(status().isNotFound());
        mvc.perform(post("/api/admin/reindex").header(HttpHeaders.AUTHORIZATION, "Bearer " + user.token())).andExpect(status().isNotFound());
    }
}
