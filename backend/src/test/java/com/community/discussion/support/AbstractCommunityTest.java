package com.community.discussion.support;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Helpers for tests of communities with visibility, membership and roles. A test creates its own communities (random
 * slugs) and everything it made is removed afterwards, so the five seeded communities stay the only others.
 */
public abstract class AbstractCommunityTest extends AbstractVoteTest {

    private final List<String> created = new ArrayList<>();

    protected String newSlug() {
        String slug = "t_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        created.add(slug);
        return slug;
    }

    @AfterEach
    void removeCommunitiesThisTestCreated() {
        for (String slug : created) {
            String posts = "SELECT id FROM posts WHERE community_id = (SELECT id FROM communities WHERE slug = :s)";
            jdbc.sql("DELETE FROM votes WHERE target_type = 'COMMENT' AND target_id IN (SELECT id FROM comments WHERE post_id IN (" + posts + "))").param("s", slug).update();
            jdbc.sql("DELETE FROM votes WHERE target_type = 'POST' AND target_id IN (" + posts + ")").param("s", slug).update();
            jdbc.sql("DELETE FROM comments WHERE parent_id IS NOT NULL AND post_id IN (" + posts + ")").param("s", slug).update();
            jdbc.sql("DELETE FROM comments WHERE post_id IN (" + posts + ")").param("s", slug).update();
            jdbc.sql("DELETE FROM posts WHERE community_id = (SELECT id FROM communities WHERE slug = :s)").param("s", slug).update();
            jdbc.sql("DELETE FROM reports WHERE community_id = (SELECT id FROM communities WHERE slug = :s)").param("s", slug).update();
            jdbc.sql("DELETE FROM community_members WHERE community_id = (SELECT id FROM communities WHERE slug = :s)").param("s", slug).update();
            jdbc.sql("DELETE FROM communities WHERE slug = :s").param("s", slug).update();
        }
        created.clear();
    }

    /** Any request, with an optional token and JSON body. */
    protected ResultActions call(HttpMethod method, String token, String path, String json) throws Exception {
        var request = request(method, path);
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        if (json != null) {
            request.contentType(MediaType.APPLICATION_JSON).characterEncoding(StandardCharsets.UTF_8).content(json.getBytes(StandardCharsets.UTF_8));
        }
        return mvc.perform(request);
    }

    protected int statusOf(HttpMethod method, String token, String path, String json) throws Exception {
        return call(method, token, path, json).andReturn().getResponse().getStatus();
    }

    /** Creates a community through the API and returns its slug. */
    protected String createCommunity(Session owner, String visibility) throws Exception {
        String slug = newSlug();
        String body = "{\"slug\":\"" + slug + "\",\"name\":\"Community " + slug + "\",\"description\":\"About " + slug + "\""
                + (visibility == null ? "" : ",\"visibility\":\"" + visibility + "\"") + "}";
        call(HttpMethod.POST, owner.token(), "/api/communities", body).andExpect(status().isCreated());
        return slug;
    }

    /** Puts a user into a community with exactly this role and status, straight in SQL (for setting a scene fast). */
    protected void setMember(String slug, Session user, String role, String status) {
        jdbc.sql("""
                        INSERT INTO community_members (community_id, user_id, role, status, created_at)
                        VALUES ((SELECT id FROM communities WHERE slug = :s), :u, :role, :status, UTC_TIMESTAMP(3))
                        ON DUPLICATE KEY UPDATE role = VALUES(role), status = VALUES(status)""")
                .param("s", slug).param("u", user.id()).param("role", role).param("status", status).update();
    }

    protected void removeMember(String slug, Session user) {
        jdbc.sql("DELETE FROM community_members WHERE community_id = (SELECT id FROM communities WHERE slug = :s) AND user_id = :u")
                .param("s", slug).param("u", user.id()).update();
    }

    protected Object jsonField(ResultActions result, String path) throws Exception {
        return JsonPath.read(body(result.andReturn()), path);
    }
}
