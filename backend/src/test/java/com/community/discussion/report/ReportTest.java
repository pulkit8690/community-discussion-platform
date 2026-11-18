package com.community.discussion.report;

import com.community.discussion.support.AbstractCommunityTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * NEVER CUT: reports. One per (reporter, item) and idempotent; never your own content; only what you may read; only the owner
 * and admins list and resolve; REMOVE goes through the moderation service (so a post removal writes its outbox row).
 */
class ReportTest extends AbstractCommunityTest {

    private String reason(String reason, String details) {
        return "{\"reason\":\"" + reason + "\"" + (details == null ? "" : ",\"details\":" + quote(details)) + "}";
    }

    @Test
    void reportingIsIdempotentNeverYourOwnContentAndOnlyWhatYouMayRead() throws Exception {
        Session owner = registerAndLogin();
        Session author = registerAndLogin();
        Session reporter = registerAndLogin();
        Session outsider = registerAndLogin();
        String open = createCommunity(owner, "PUBLIC");
        String closed = createCommunity(owner, "PRIVATE");
        setMember(closed, reporter, "MEMBER", "ACTIVE");
        setMember(closed, author, "MEMBER", "ACTIVE");
        long post = createPostIn(open, author, "Open post", "text");
        long comment = addComment(author, post, "a comment");
        long privatePost = createPostIn(closed, author, "Closed post", "text");

        var first = call(HttpMethod.POST, reporter.token(), "/api/posts/" + post + "/report", reason("SPAM", "  buy now  "))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("OPEN")).andExpect(jsonPath("$.reason").value("SPAM"))
                .andExpect(jsonPath("$.details").value("buy now")).andExpect(jsonPath("$.reporter").value(reporter.username()))
                .andExpect(jsonPath("$.targetType").value("POST")).andReturn();
        // a repeat (even with another reason) returns the SAME report and adds no row
        call(HttpMethod.POST, reporter.token(), "/api/posts/" + post + "/report", reason("OTHER", null)).andExpect(status().isOk())
                .andExpect(jsonPath("$.reason").value("SPAM"));
        assertThat(count("SELECT COUNT(*) FROM reports WHERE reporter_id = " + reporter.id())).isEqualTo(1);
        assertThat(body(first)).doesNotContain(reporter.email());
        call(HttpMethod.POST, reporter.token(), "/api/comments/" + comment + "/report", reason("HARASSMENT", null)).andExpect(status().isOk())
                .andExpect(jsonPath("$.targetType").value("COMMENT")).andExpect(jsonPath("$.postId").value(post));

        assertThat(statusOf(HttpMethod.POST, null, "/api/posts/" + post + "/report", reason("SPAM", null))).isEqualTo(401);
        assertThat(statusOf(HttpMethod.POST, author.token(), "/api/posts/" + post + "/report", reason("SPAM", null))).as("own post").isEqualTo(400);
        assertThat(statusOf(HttpMethod.POST, author.token(), "/api/comments/" + comment + "/report", reason("SPAM", null))).as("own comment").isEqualTo(400);
        assertThat(statusOf(HttpMethod.POST, reporter.token(), "/api/posts/999999999/report", reason("SPAM", null))).isEqualTo(404);
        assertThat(statusOf(HttpMethod.POST, outsider.token(), "/api/posts/" + privatePost + "/report", reason("SPAM", null))).as("a private post you cannot read").isEqualTo(404);
        assertThat(statusOf(HttpMethod.POST, reporter.token(), "/api/posts/" + privatePost + "/report", reason("SPAM", null))).as("a member can").isEqualTo(200);
        assertThat(statusOf(HttpMethod.POST, outsider.token(), "/api/posts/" + post + "/report", reason("NOT_A_REASON", null))).isEqualTo(400);
        assertThat(statusOf(HttpMethod.POST, outsider.token(), "/api/posts/" + post + "/report", reason("SPAM", "x".repeat(501)))).isEqualTo(400);

        long deleted = createPostIn(open, author, "Deleted post", "text");
        call(HttpMethod.DELETE, author.token(), "/api/posts/" + deleted, null).andExpect(status().isNoContent());
        assertThat(statusOf(HttpMethod.POST, reporter.token(), "/api/posts/" + deleted + "/report", reason("SPAM", null))).as("already deleted").isEqualTo(409);
    }

    @Test
    void onlyTheOwnerAndAdminsListAndResolveAndDismissClosesTheReport() throws Exception {
        Session owner = registerAndLogin();
        Session admin = registerAndLogin();
        Session member = registerAndLogin();
        Session author = registerAndLogin();
        String slug = createCommunity(owner, "PUBLIC");
        setMember(slug, admin, "ADMIN", "ACTIVE");
        setMember(slug, member, "MEMBER", "ACTIVE");
        long post = createPostIn(slug, author, "Reported post", "text");
        long reportId = ((Number) jsonField(call(HttpMethod.POST, member.token(), "/api/posts/" + post + "/report", reason("OFF_TOPIC", null)), "$.id")).longValue();
        String list = "/api/communities/" + slug + "/reports";

        assertThat(statusOf(HttpMethod.GET, null, list, null)).isEqualTo(401);
        assertThat(statusOf(HttpMethod.GET, member.token(), list, null)).as("a member").isEqualTo(403);
        assertThat(statusOf(HttpMethod.GET, author.token(), list, null)).as("a reader, not a moderator").isEqualTo(403);
        for (Session moderator : new Session[]{admin, owner}) {
            call(HttpMethod.GET, moderator.token(), list, null).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items", hasSize(1))).andExpect(jsonPath("$.items[0].id").value(reportId))
                    .andExpect(jsonPath("$.items[0].excerpt").value("Reported post")).andExpect(jsonPath("$.items[0].reporter").value(member.username()))
                    .andExpect(jsonPath("$.page").value(0)).andExpect(jsonPath("$.hasNext").value(false));
        }
        call(HttpMethod.GET, owner.token(), list + "?status=DISMISSED", null).andExpect(jsonPath("$.items", hasSize(0)));
        assertThat(statusOf(HttpMethod.GET, owner.token(), list + "?status=BOGUS", null)).isEqualTo(400);

        String resolve = "/api/reports/" + reportId + "/resolve";
        assertThat(statusOf(HttpMethod.POST, null, resolve, "{\"action\":\"DISMISS\"}")).isEqualTo(401);
        assertThat(statusOf(HttpMethod.POST, member.token(), resolve, "{\"action\":\"DISMISS\"}")).isEqualTo(403);
        assertThat(statusOf(HttpMethod.POST, owner.token(), "/api/reports/999999999/resolve", "{\"action\":\"DISMISS\"}")).isEqualTo(404);
        assertThat(statusOf(HttpMethod.POST, owner.token(), resolve, "{\"action\":\"EXPLODE\"}")).isEqualTo(400);

        call(HttpMethod.POST, admin.token(), resolve, "{\"action\":\"DISMISS\"}").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DISMISSED"));
        assertThat(statusOf(HttpMethod.POST, owner.token(), resolve, "{\"action\":\"DISMISS\"}")).as("already resolved").isEqualTo(409);
        call(HttpMethod.GET, owner.token(), list, null).andExpect(jsonPath("$.items", hasSize(0)));
        call(HttpMethod.GET, owner.token(), list + "?status=DISMISSED", null).andExpect(jsonPath("$.items", hasSize(1)));
        // the post is untouched by a dismissal
        call(HttpMethod.GET, null, "/api/posts/" + post, null).andExpect(jsonPath("$.post.removed").value(false));
    }

    @Test
    void resolvingWithRemoveRemovesThePostThroughTheSameServiceAndWritesTheOutboxRow() throws Exception {
        Session owner = registerAndLogin();
        Session member = registerAndLogin();
        Session other = registerAndLogin();
        Session author = registerAndLogin();
        String slug = createCommunity(owner, "PUBLIC");
        long post = createPostIn(slug, author, "Bad post", "text");
        long comment = addComment(author, post, "bad comment");
        long postReport = ((Number) jsonField(call(HttpMethod.POST, member.token(), "/api/posts/" + post + "/report", reason("SPAM", null)), "$.id")).longValue();
        call(HttpMethod.POST, other.token(), "/api/posts/" + post + "/report", reason("SPAM", null)).andExpect(status().isOk()); // a second reporter
        long commentReport = ((Number) jsonField(call(HttpMethod.POST, member.token(), "/api/comments/" + comment + "/report", reason("HARASSMENT", null)), "$.id")).longValue();

        call(HttpMethod.POST, owner.token(), "/api/reports/" + postReport + "/resolve", "{\"action\":\"REMOVE\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIONED"));
        call(HttpMethod.GET, null, "/api/posts/" + post, null).andExpect(jsonPath("$.post.removed").value(true));
        assertThat(count("SELECT COUNT(*) FROM outbox WHERE aggregate_id = " + post + " AND event_type = 'post.deleted'")).isEqualTo(1);
        // every open report of that post is closed with it
        assertThat(count("SELECT COUNT(*) FROM reports WHERE target_type = 'POST' AND target_id = " + post + " AND status = 'ACTIONED'")).isEqualTo(2);

        call(HttpMethod.POST, owner.token(), "/api/reports/" + commentReport + "/resolve", "{\"action\":\"REMOVE\"}").andExpect(status().isOk());
        call(HttpMethod.GET, null, "/api/posts/" + post, null).andExpect(jsonPath("$.comments[0].removed").value(true));
    }
}
