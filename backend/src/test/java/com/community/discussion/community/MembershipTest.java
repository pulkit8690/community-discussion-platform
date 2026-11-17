package com.community.discussion.community;

import com.community.discussion.support.AbstractCommunityTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * NEVER CUT where it is a permission matrix: who may join, leave, approve, remove and change roles, and the rules that keep
 * the owner in place. Also joining twice or in parallel, member counts, and what the community list and the single
 * community show to whom.
 */
class MembershipTest extends AbstractCommunityTest {

    private String membership(String slug) {
        return "/api/communities/" + slug + "/membership";
    }

    private String decision(String value) {
        return "{\"decision\":\"" + value + "\"}";
    }

    private String roleBody(String role) {
        return "{\"role\":\"" + role + "\"}";
    }

    // ---- creating ------------------------------------------------------------------------------

    @Test
    void creatingGivesTheCreatorAnOwnerRowAndVisibilityIsPublicByDefault() throws Exception {
        Session owner = registerAndLogin();
        String open = createCommunity(owner, null);
        String closed = createCommunity(owner, "PRIVATE");

        call(HttpMethod.GET, owner.token(), "/api/communities/" + open, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.visibility").value("PUBLIC"))
                .andExpect(jsonPath("$.memberCount").value(1))
                .andExpect(jsonPath("$.admins[0]").value(owner.username()))
                .andExpect(jsonPath("$.myMembership.role").value("OWNER"))
                .andExpect(jsonPath("$.myMembership.status").value("ACTIVE"));
        call(HttpMethod.GET, null, "/api/communities/" + closed, null).andExpect(status().isOk()) // public info, no token
                .andExpect(jsonPath("$.visibility").value("PRIVATE"))
                .andExpect(jsonPath("$.name").value("Community " + closed))
                .andExpect(jsonPath("$.myMembership").value(nullValue()));
        assertThat(count("SELECT COUNT(*) FROM community_members WHERE role = 'OWNER' AND user_id = " + owner.id())).isGreaterThanOrEqualTo(2);
    }

    @Test
    void anInvalidVisibilityIs400() throws Exception {
        Session owner = registerAndLogin();
        call(HttpMethod.POST, owner.token(), "/api/communities",
                "{\"slug\":\"" + newSlug() + "\",\"name\":\"x\",\"visibility\":\"SECRET\"}")
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    // ---- joining and leaving ---------------------------------------------------------------------

    @Test
    void joiningAPublicCommunityIsImmediateAndIdempotentAndSeededOnesAreJoinable() throws Exception {
        Session owner = registerAndLogin();
        Session user = registerAndLogin();
        String slug = createCommunity(owner, "PUBLIC");

        for (int i = 0; i < 2; i++) {
            call(HttpMethod.PUT, user.token(), membership(slug), null).andExpect(status().isOk())
                    .andExpect(jsonPath("$.role").value("MEMBER")).andExpect(jsonPath("$.status").value("ACTIVE"));
        }
        assertThat(count("SELECT COUNT(*) FROM community_members WHERE user_id = " + user.id())).isEqualTo(1);
        call(HttpMethod.GET, null, "/api/communities/" + slug, null).andExpect(jsonPath("$.memberCount").value(2));

        call(HttpMethod.PUT, user.token(), membership("java"), null).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"));
        call(HttpMethod.DELETE, user.token(), membership("java"), null).andExpect(status().isNoContent());
        assertThat(statusOf(HttpMethod.PUT, null, membership(slug), null)).isEqualTo(401);
    }

    @Test
    void joiningAPrivateCommunityIsAPendingRequestThatChangesNothingWhenRepeatedAndCanBeCancelled() throws Exception {
        Session owner = registerAndLogin();
        Session user = registerAndLogin();
        String slug = createCommunity(owner, "PRIVATE");

        for (int i = 0; i < 2; i++) {
            call(HttpMethod.PUT, user.token(), membership(slug), null).andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("PENDING"));
        }
        call(HttpMethod.GET, null, "/api/communities/" + slug, null).andExpect(jsonPath("$.memberCount").value(1)); // pending does not count
        call(HttpMethod.GET, user.token(), "/api/communities/" + slug + "/feed", null).andExpect(status().isForbidden());

        call(HttpMethod.DELETE, user.token(), membership(slug), null).andExpect(status().isNoContent()); // cancel
        assertThat(count("SELECT COUNT(*) FROM community_members WHERE user_id = " + user.id())).isZero();
        call(HttpMethod.DELETE, user.token(), membership(slug), null).andExpect(status().isNoContent()); // nothing to leave: still 204
    }

    @Test
    void theOwnerCannotLeave() throws Exception {
        Session owner = registerAndLogin();
        String slug = createCommunity(owner, "PUBLIC");
        call(HttpMethod.DELETE, owner.token(), membership(slug), null).andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        call(HttpMethod.PUT, owner.token(), membership(slug), null).andExpect(jsonPath("$.role").value("OWNER")); // asking to join changes nothing
    }

    /** Race-safe: eight parallel requests by one user end as ONE row. */
    @Test
    void eightParallelJoinRequestsByOneUserMakeOneRow() throws Exception {
        Session owner = registerAndLogin();
        Session user = registerAndLogin();
        String slug = createCommunity(owner, "PRIVATE");
        List<Callable<Integer>> tasks = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            tasks.add(() -> statusOf(HttpMethod.PUT, user.token(), membership(slug), null));
        }
        assertThat(inParallel(tasks)).containsOnly(200);
        assertThat(count("SELECT COUNT(*) FROM community_members WHERE user_id = " + user.id())).isEqualTo(1);
    }

    // ---- join requests: owner and admin only ----------------------------------------------------

    @Test
    void joinRequestsAreAnsweredByOwnersAndAdminsOnlyAndApprovalGrantsAccess() throws Exception {
        Session owner = registerAndLogin();
        Session admin = registerAndLogin();
        Session member = registerAndLogin();
        Session asker = registerAndLogin();
        String slug = createCommunity(owner, "PRIVATE");
        setMember(slug, admin, "ADMIN", "ACTIVE");
        setMember(slug, member, "MEMBER", "ACTIVE");
        call(HttpMethod.PUT, asker.token(), membership(slug), null).andExpect(jsonPath("$.status").value("PENDING"));
        String requests = "/api/communities/" + slug + "/join-requests";

        assertThat(statusOf(HttpMethod.GET, null, requests, null)).isEqualTo(401);
        assertThat(statusOf(HttpMethod.GET, member.token(), requests, null)).isEqualTo(403);
        assertThat(statusOf(HttpMethod.GET, asker.token(), requests, null)).isEqualTo(403);
        call(HttpMethod.GET, admin.token(), requests, null).andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1))).andExpect(jsonPath("$[0].username").value(asker.username()));
        call(HttpMethod.GET, owner.token(), requests, null).andExpect(status().isOk());

        assertThat(statusOf(HttpMethod.PUT, member.token(), requests + "/" + asker.username(), decision("APPROVE"))).isEqualTo(403);
        assertThat(statusOf(HttpMethod.PUT, asker.token(), requests + "/" + asker.username(), decision("APPROVE"))).isEqualTo(403);
        call(HttpMethod.GET, asker.token(), "/api/communities/" + slug + "/feed", null).andExpect(status().isForbidden());

        call(HttpMethod.PUT, admin.token(), requests + "/" + asker.username(), decision("APPROVE")).andExpect(status().isNoContent());
        call(HttpMethod.GET, asker.token(), "/api/communities/" + slug + "/feed", null).andExpect(status().isOk());
        call(HttpMethod.GET, asker.token(), "/api/communities/" + slug, null).andExpect(jsonPath("$.myMembership.status").value("ACTIVE"));
        // approving twice, or approving nobody, is a 404
        assertThat(statusOf(HttpMethod.PUT, owner.token(), requests + "/" + asker.username(), decision("APPROVE"))).isEqualTo(404);
        assertThat(statusOf(HttpMethod.PUT, owner.token(), requests + "/no_such_user_x", decision("APPROVE"))).isEqualTo(404);
        assertThat(statusOf(HttpMethod.PUT, owner.token(), requests + "/" + asker.username(), "{\"decision\":\"MAYBE\"}")).isEqualTo(400);
    }

    @Test
    void rejectingDeletesTheRowSoTheUserCanAskAgain() throws Exception {
        Session owner = registerAndLogin();
        Session asker = registerAndLogin();
        String slug = createCommunity(owner, "PRIVATE");
        call(HttpMethod.PUT, asker.token(), membership(slug), null);
        call(HttpMethod.PUT, owner.token(), "/api/communities/" + slug + "/join-requests/" + asker.username(), decision("REJECT")).andExpect(status().isNoContent());
        assertThat(count("SELECT COUNT(*) FROM community_members WHERE user_id = " + asker.id())).isZero();
        call(HttpMethod.PUT, asker.token(), membership(slug), null).andExpect(jsonPath("$.status").value("PENDING"));
    }

    // ---- the role matrix -------------------------------------------------------------------------

    @Test
    void theMemberListIsForLeadersAndShowsUsernamesNeverEmails() throws Exception {
        Session owner = registerAndLogin();
        Session admin = registerAndLogin();
        Session member = registerAndLogin();
        Session pending = registerAndLogin();
        String slug = createCommunity(owner, "PRIVATE");
        setMember(slug, admin, "ADMIN", "ACTIVE");
        setMember(slug, member, "MEMBER", "ACTIVE");
        setMember(slug, pending, "MEMBER", "PENDING");
        String members = "/api/communities/" + slug + "/members";

        assertThat(statusOf(HttpMethod.GET, null, members, null)).isEqualTo(401);
        assertThat(statusOf(HttpMethod.GET, member.token(), members, null)).isEqualTo(403);
        assertThat(statusOf(HttpMethod.GET, pending.token(), members, null)).isEqualTo(403);
        var result = call(HttpMethod.GET, admin.token(), members, null).andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3))) // the pending one is not a member
                .andExpect(jsonPath("$[0].username").value(owner.username())).andExpect(jsonPath("$[0].role").value("OWNER"))
                .andExpect(jsonPath("$[1].role").value("ADMIN")).andExpect(jsonPath("$[2].role").value("MEMBER")).andReturn();
        assertThat(body(result)).doesNotContain("@").doesNotContain("email");
        call(HttpMethod.GET, null, "/api/communities/" + slug, null).andExpect(jsonPath("$.memberCount").value(3))
                .andExpect(jsonPath("$.admins", hasSize(2)));
    }

    @Test
    void removingMembers_ownerAnyoneButSelf_adminOnlyPlainMembers() throws Exception {
        Session owner = registerAndLogin();
        Session admin = registerAndLogin();
        Session admin2 = registerAndLogin();
        Session member = registerAndLogin();
        Session member2 = registerAndLogin();
        Session outsider = registerAndLogin();
        String slug = createCommunity(owner, "PRIVATE");
        setMember(slug, admin, "ADMIN", "ACTIVE");
        setMember(slug, admin2, "ADMIN", "ACTIVE");
        setMember(slug, member, "MEMBER", "ACTIVE");
        setMember(slug, member2, "MEMBER", "ACTIVE");
        String base = "/api/communities/" + slug + "/members/";

        assertThat(statusOf(HttpMethod.DELETE, null, base + member.username(), null)).isEqualTo(401);
        assertThat(statusOf(HttpMethod.DELETE, outsider.token(), base + member.username(), null)).isEqualTo(403);
        assertThat(statusOf(HttpMethod.DELETE, member2.token(), base + member.username(), null)).isEqualTo(403);
        assertThat(statusOf(HttpMethod.DELETE, admin.token(), base + admin2.username(), null)).as("admin removing admin").isEqualTo(403);
        assertThat(statusOf(HttpMethod.DELETE, admin.token(), base + owner.username(), null)).as("admin removing owner").isEqualTo(403);
        assertThat(statusOf(HttpMethod.DELETE, admin.token(), base + admin.username(), null)).as("admin removing self").isEqualTo(403);
        assertThat(statusOf(HttpMethod.DELETE, owner.token(), base + owner.username(), null)).as("owner removing self").isEqualTo(409);
        assertThat(statusOf(HttpMethod.DELETE, owner.token(), base + "no_such_user_x", null)).isEqualTo(404);
        assertThat(statusOf(HttpMethod.DELETE, owner.token(), base + outsider.username(), null)).as("not a member").isEqualTo(404);

        assertThat(statusOf(HttpMethod.DELETE, admin.token(), base + member.username(), null)).as("admin removing a member").isEqualTo(204);
        assertThat(statusOf(HttpMethod.DELETE, owner.token(), base + admin2.username(), null)).as("owner removing an admin").isEqualTo(204);
        assertThat(statusOf(HttpMethod.DELETE, owner.token(), base + member2.username(), null)).as("owner removing a member").isEqualTo(204);
        // removed members lose access
        call(HttpMethod.GET, member.token(), "/api/communities/" + slug + "/feed", null).andExpect(status().isForbidden());
        call(HttpMethod.GET, admin2.token(), "/api/communities/" + slug + "/feed", null).andExpect(status().isForbidden());
        call(HttpMethod.GET, null, "/api/communities/" + slug, null).andExpect(jsonPath("$.memberCount").value(2)); // owner and the remaining admin
    }

    @Test
    void onlyTheOwnerChangesRolesAndOnlyOfActiveNonOwnerMembers() throws Exception {
        Session owner = registerAndLogin();
        Session admin = registerAndLogin();
        Session member = registerAndLogin();
        Session pending = registerAndLogin();
        String slug = createCommunity(owner, "PUBLIC");
        setMember(slug, admin, "ADMIN", "ACTIVE");
        setMember(slug, member, "MEMBER", "ACTIVE");
        setMember(slug, pending, "MEMBER", "PENDING");
        String role = "/api/communities/" + slug + "/members/";

        assertThat(statusOf(HttpMethod.PUT, null, role + member.username() + "/role", roleBody("ADMIN"))).isEqualTo(401);
        assertThat(statusOf(HttpMethod.PUT, member.token(), role + member.username() + "/role", roleBody("ADMIN"))).as("member promoting self").isEqualTo(403);
        assertThat(statusOf(HttpMethod.PUT, admin.token(), role + member.username() + "/role", roleBody("ADMIN"))).as("admin promoting").isEqualTo(403);
        assertThat(statusOf(HttpMethod.PUT, admin.token(), role + admin.username() + "/role", roleBody("MEMBER"))).as("admin demoting self").isEqualTo(403);
        assertThat(statusOf(HttpMethod.PUT, owner.token(), role + owner.username() + "/role", roleBody("MEMBER"))).as("owner role").isEqualTo(409);
        assertThat(statusOf(HttpMethod.PUT, owner.token(), role + pending.username() + "/role", roleBody("ADMIN"))).as("pending target").isEqualTo(409);
        assertThat(statusOf(HttpMethod.PUT, owner.token(), role + member.username() + "/role", roleBody("OWNER"))).as("cannot create a second owner").isEqualTo(400);
        assertThat(statusOf(HttpMethod.PUT, owner.token(), role + "no_such_user_x/role", roleBody("ADMIN"))).isEqualTo(404);

        call(HttpMethod.PUT, owner.token(), role + member.username() + "/role", roleBody("ADMIN")).andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("ADMIN")).andExpect(jsonPath("$.username").value(member.username()));
        // the promoted user can now answer join requests
        assertThat(statusOf(HttpMethod.GET, member.token(), "/api/communities/" + slug + "/join-requests", null)).isEqualTo(200);
        call(HttpMethod.PUT, owner.token(), role + member.username() + "/role", roleBody("MEMBER")).andExpect(jsonPath("$.role").value("MEMBER"));
        assertThat(statusOf(HttpMethod.GET, member.token(), "/api/communities/" + slug + "/join-requests", null)).isEqualTo(403);
    }

    // ---- what the list and the single community show ---------------------------------------------

    @Test
    void thePrivateCommunityAppearsInTheListByNameOnlyUnlessYouAreAMember() throws Exception {
        Session owner = registerAndLogin();
        Session outsider = registerAndLogin();
        Session pending = registerAndLogin();
        String slug = createCommunity(owner, "PRIVATE");
        setMember(slug, pending, "MEMBER", "PENDING");
        String mine = "$[?(@.slug == '" + slug + "')]";

        for (String token : new String[]{null, outsider.token(), pending.token()}) {
            call(HttpMethod.GET, token, "/api/communities", null).andExpect(status().isOk())
                    .andExpect(jsonPath(mine + ".name").value(hasItem("Community " + slug)))
                    .andExpect(jsonPath(mine + ".visibility").value(hasItem("PRIVATE")))
                    .andExpect(jsonPath(mine + ".description").value(hasItem(nullValue())))
                    .andExpect(jsonPath(mine + ".ownerName").value(hasItem(nullValue())))
                    .andExpect(jsonPath(mine + ".memberCount").value(hasItem(nullValue())))
                    .andExpect(jsonPath(mine + ".admins[0]").doesNotExist());
        }
        call(HttpMethod.GET, pending.token(), "/api/communities", null).andExpect(jsonPath(mine + ".myMembership.status").value(hasItem("PENDING")));
        call(HttpMethod.GET, owner.token(), "/api/communities", null).andExpect(jsonPath(mine + ".description").value(hasItem("About " + slug)))
                .andExpect(jsonPath(mine + ".memberCount").value(hasItem(1)));
    }

    @Test
    void membershipEndpointsOnADeletedOrUnknownCommunityAre404() throws Exception {
        Session owner = registerAndLogin();
        Session user = registerAndLogin();
        String slug = createCommunity(owner, "PUBLIC");
        call(HttpMethod.DELETE, owner.token(), "/api/communities/" + slug, null).andExpect(status().isNoContent());
        for (String s : new String[]{slug, "no_such_community"}) {
            assertThat(statusOf(HttpMethod.PUT, user.token(), membership(s), null)).as(s).isEqualTo(404);
            assertThat(statusOf(HttpMethod.DELETE, user.token(), membership(s), null)).isEqualTo(404);
            assertThat(statusOf(HttpMethod.GET, owner.token(), "/api/communities/" + s + "/members", null)).isEqualTo(404);
            assertThat(statusOf(HttpMethod.GET, owner.token(), "/api/communities/" + s + "/join-requests", null)).isEqualTo(404);
        }
    }
}
