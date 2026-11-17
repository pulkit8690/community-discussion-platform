package com.community.discussion.community;

import com.community.discussion.support.AbstractCommunityTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * NEVER CUT. The visibility matrix: every endpoint that returns or accepts post, comment or vote data, for every kind of
 * caller, against a PRIVATE community and against a PUBLIC one. The rule (CommunityAccess / PostVisibility): a private
 * community is read and written by its ACTIVE members only; addressed by slug a non-member gets a 403 carrying the
 * community's public info, addressed by a post or comment id they get a 404 (the API never confirms the post exists).
 */
class VisibilityMatrixTest extends AbstractCommunityTest {

    private static final String[] ACTORS = {"anonymous", "outsider", "pending", "member", "admin", "owner"};

    private Session owner;
    private final Map<String, Session> actor = new LinkedHashMap<>();

    private void scene() throws Exception {
        owner = registerAndLogin();
        actor.put("outsider", registerAndLogin());
        actor.put("pending", registerAndLogin());
        actor.put("member", registerAndLogin());
        actor.put("admin", registerAndLogin());
        actor.put("owner", owner);
    }

    private String tokenOf(String who) {
        return who.equals("anonymous") ? null : actor.get(who).token();
    }

    private void membersOf(String slug) {
        setMember(slug, actor.get("pending"), "MEMBER", "PENDING");
        setMember(slug, actor.get("member"), "MEMBER", "ACTIVE");
        setMember(slug, actor.get("admin"), "ADMIN", "ACTIVE");
    }

    /** One operation against every actor: the expected status of each, in the order of ACTORS. */
    private void check(String what, HttpMethod method, String path, String json, int... expected) throws Exception {
        assertThat(expected).hasSize(ACTORS.length);
        for (int i = 0; i < ACTORS.length; i++) {
            assertThat(statusOf(method, tokenOf(ACTORS[i]), path, json))
                    .as("%s as %s: %s %s", what, ACTORS[i], method, path).isEqualTo(expected[i]);
        }
    }

    @Test
    void aPrivateCommunityIsReadAndWrittenByItsActiveMembersOnly() throws Exception {
        scene();
        String slug = createCommunity(owner, "PRIVATE");
        membersOf(slug);
        String secret = "secret" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        long post = createPostIn(slug, owner, "Title " + secret, "Body " + secret);
        long comment = addComment(owner, post, "a comment " + secret);
        long postToDelete = createPostIn(slug, owner, "Delete me " + secret, "body");
        long commentToDelete = addComment(owner, postToDelete, "delete me too");

        //                                                  anonymous outsider pending member admin owner
        check("feed", HttpMethod.GET, "/api/communities/" + slug + "/feed", null, 403, 403, 403, 200, 200, 200);
        check("thread", HttpMethod.GET, "/api/posts/" + post, null, 404, 404, 404, 200, 200, 200);
        check("create a post", HttpMethod.POST, "/api/communities/" + slug + "/posts", postBody("Another", "body"), 401, 403, 403, 201, 201, 201);
        check("comment", HttpMethod.POST, "/api/posts/" + post + "/comments", commentBody("hi"), 401, 404, 404, 201, 201, 201);
        check("reply", HttpMethod.POST, "/api/comments/" + comment + "/replies", commentBody("re"), 401, 404, 404, 201, 201, 201);
        check("vote on the post", HttpMethod.PUT, "/api/posts/" + post + "/vote", "{\"value\":1}", 401, 404, 404, 200, 200, 200);
        check("vote on the comment", HttpMethod.PUT, "/api/comments/" + comment + "/vote", "{\"value\":1}", 401, 404, 404, 200, 200, 200);
        // deleting: a non-member never learns the post exists (404); a member who is not the author gets 403; the author 204
        check("delete the post", HttpMethod.DELETE, "/api/posts/" + postToDelete, null, 401, 404, 404, 403, 403, 204);
        check("delete the comment", HttpMethod.DELETE, "/api/comments/" + commentToDelete, null, 401, 404, 404, 403, 403, 204);

        // search never shows the private post to anyone who may not read it (indexing is off here, so this is the keyword path)
        for (String who : ACTORS) {
            String json = body(call(HttpMethod.GET, tokenOf(who), "/api/search?q=" + secret, null).andExpect(status().isOk()).andReturn());
            boolean sees = who.equals("member") || who.equals("admin") || who.equals("owner");
            assertThat(json.contains("Title " + secret)).as("search as %s", who).isEqualTo(sees);
        }
    }

    @Test
    void theForbiddenFeedCarriesThePublicInfoAndNothingElse() throws Exception {
        scene();
        String slug = createCommunity(owner, "PRIVATE");
        String secret = "secret" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        createPostIn(slug, owner, "Title " + secret, "Body " + secret);

        for (String who : new String[]{"anonymous", "outsider"}) {
            var result = call(HttpMethod.GET, tokenOf(who), "/api/communities/" + slug + "/feed", null)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.title").value("Private community"))
                    .andExpect(jsonPath("$.community.slug").value(slug))
                    .andExpect(jsonPath("$.community.name").value("Community " + slug))
                    .andExpect(jsonPath("$.community.visibility").value("PRIVATE"))
                    .andExpect(jsonPath("$.community.memberCount").value(1))
                    .andReturn();
            assertThat(body(result)).as(who).doesNotContain(secret).doesNotContain("\"email\"").doesNotContain("@");
        }
        // a pending request is visible to the caller in myMembership, so the UI can say "Pending"
        setMember(slug, actor.get("pending"), "MEMBER", "PENDING");
        call(HttpMethod.GET, tokenOf("pending"), "/api/communities/" + slug + "/feed", null).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.community.myMembership.status").value("PENDING"));
    }

    @Test
    void aPublicCommunityNeedsNoMembershipForAnythingExceptWritingNeedsALogin() throws Exception {
        scene();
        String slug = createCommunity(owner, null); // visibility omitted = PUBLIC
        long post = createPostIn(slug, owner, "Open post", "body");
        long comment = addComment(owner, post, "open comment");

        //                                              anonymous outsider pending member admin owner   (no rows exist for the first three roles here)
        check("feed", HttpMethod.GET, "/api/communities/" + slug + "/feed", null, 200, 200, 200, 200, 200, 200);
        check("thread", HttpMethod.GET, "/api/posts/" + post, null, 200, 200, 200, 200, 200, 200);
        check("create a post", HttpMethod.POST, "/api/communities/" + slug + "/posts", postBody("Another", "body"), 401, 201, 201, 201, 201, 201);
        check("comment", HttpMethod.POST, "/api/posts/" + post + "/comments", commentBody("hi"), 401, 201, 201, 201, 201, 201);
        check("reply", HttpMethod.POST, "/api/comments/" + comment + "/replies", commentBody("re"), 401, 201, 201, 201, 201, 201);
        check("vote", HttpMethod.PUT, "/api/posts/" + post + "/vote", "{\"value\":1}", 401, 200, 200, 200, 200, 200);
    }

    @Test
    void whoIsRemovedFromAPrivateCommunityLosesEverythingAtOnceIncludingTheirOwnPosts() throws Exception {
        scene();
        String slug = createCommunity(owner, "PRIVATE");
        Session member = actor.get("member");
        setMember(slug, member, "MEMBER", "ACTIVE");
        long theirPost = createPostIn(slug, member, "Written while a member", "body");
        long theirComment = addComment(member, theirPost, "mine");
        call(HttpMethod.GET, member.token(), "/api/communities/" + slug + "/feed", null).andExpect(status().isOk());

        removeMember(slug, member);

        call(HttpMethod.GET, member.token(), "/api/communities/" + slug + "/feed", null).andExpect(status().isForbidden());
        call(HttpMethod.GET, member.token(), "/api/posts/" + theirPost, null).andExpect(status().isNotFound());
        call(HttpMethod.DELETE, member.token(), "/api/posts/" + theirPost, null).andExpect(status().isNotFound());
        call(HttpMethod.DELETE, member.token(), "/api/comments/" + theirComment, null).andExpect(status().isNotFound());
        call(HttpMethod.PUT, member.token(), "/api/posts/" + theirPost + "/vote", "{\"value\":1}").andExpect(status().isNotFound());
        // the content itself is untouched
        assertThat(count("SELECT COUNT(*) FROM posts WHERE id = " + theirPost + " AND deleted_at IS NULL")).isEqualTo(1);
    }

    /** The feed cache is shared per community, so the access check must run BEFORE it: a cached private page is never served to a non-member. */
    @Test
    void aCachedPrivateFeedIsNeverServedToAnonymousOutsidersPendingOrRemovedUsers() throws Exception {
        scene();
        String slug = createCommunity(owner, "PRIVATE");
        Session member = actor.get("member");
        setMember(slug, member, "MEMBER", "ACTIVE");
        setMember(slug, actor.get("pending"), "MEMBER", "PENDING");
        createPostIn(slug, owner, "Cached secret", "body");
        long communityId = jdbc.sql("SELECT id FROM communities WHERE slug = :s").param("s", slug).query(Long.class).single();

        call(HttpMethod.GET, member.token(), "/api/communities/" + slug + "/feed", null).andExpect(status().isOk()); // primes the cache
        // (page 0 size 20 is the cacheable shape; the second call proves the page really is cached)
        call(HttpMethod.GET, member.token(), "/api/communities/" + slug + "/feed", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)));
        assertThat(jdbc.sql("SELECT COUNT(*) FROM community_members WHERE community_id = " + communityId).query(Integer.class).single()).isEqualTo(3);

        for (String who : new String[]{"anonymous", "outsider", "pending"}) {
            call(HttpMethod.GET, tokenOf(who), "/api/communities/" + slug + "/feed", null).andExpect(status().isForbidden());
        }
        removeMember(slug, member);
        call(HttpMethod.GET, member.token(), "/api/communities/" + slug + "/feed", null).andExpect(status().isForbidden());
    }
}
