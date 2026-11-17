package com.community.discussion.vote;

import com.community.discussion.support.AbstractVoteTest;
import com.community.discussion.support.VoteInvariant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Sequential (single-thread) behavior of the vote endpoints over HTTP. The parallel proofs are in VoteConcurrencyTest. */
class VoteEndpointTest extends AbstractVoteTest {

    // ---- A. all nine transitions, over HTTP, for a post and for a comment --------------------

    @ParameterizedTest(name = "{0}: {1} -> {2}")
    @CsvSource({
            "posts, none, 1,   1,    1",
            "posts, none, -1,  -1,  -1",
            "posts, none, 0,   none, 0",
            "posts, 1,    1,   1,    0",
            "posts, -1,   -1,  -1,   0",
            "posts, 1,    -1,  -1,  -2",
            "posts, 1,    0,   none, -1",
            "posts, -1,   1,   1,    2",
            "posts, -1,   0,   none, 1",
            "comments, none, 1,   1,    1",
            "comments, none, -1,  -1,  -1",
            "comments, none, 0,   none, 0",
            "comments, 1,    1,   1,    0",
            "comments, -1,   -1,  -1,   0",
            "comments, 1,    -1,  -1,  -2",
            "comments, 1,    0,   none, -1",
            "comments, -1,   1,   1,    2",
            "comments, -1,   0,   none, 1"
    })
    void everyTransitionLeavesTheExpectedRowAndScore(String kind, String from, int to, String expectedRow, int delta)
            throws Exception {
        Session author = registerAndLogin();
        Session other = registerAndLogin();
        Session voter = registerAndLogin();
        long postId = createPost(author, "Transitions", "body");
        Target target = kind.equals("posts") ? post(postId) : comment(addComment(author, postId, "a comment"));

        // another user's +1 makes the starting score non-zero, so a "reset to 0" bug cannot hide
        vote(other.token(), target, 1);
        if (!from.equals("none")) {
            vote(voter.token(), target, Integer.parseInt(from));
        }
        int start = scoreOf(target);

        Outcome outcome = vote(voter.token(), target, to);

        assertThat(outcome.status()).isEqualTo(200);
        assertThat(scoreIn(outcome)).isEqualTo(start + delta);
        assertThat(myVoteIn(outcome)).isEqualTo(to);
        assertThat(scoreOf(target)).isEqualTo(start + delta);
        Integer row = storedVote(voter.id(), target);
        if (expectedRow.equals("none")) {
            assertThat(row).isNull();
        } else {
            assertThat(row).isEqualTo(Integer.parseInt(expectedRow));
        }
        assertThat(rowsFor(target)).isEqualTo(1 + (row == null ? 0 : 1)); // the other user's row, plus mine if any
        VoteInvariant.assertHolds(jdbc, List.of(postId), kind.equals("comments") ? List.of(target.id()) : List.of());
    }

    // ---- B. idempotency -----------------------------------------------------------------------

    @Test
    void repeatingTheSameVoteMovesTheScoreOnceAndSwitchingAndRemovingRestoreIt() throws Exception {
        Session author = registerAndLogin();
        Session voter = registerAndLogin();
        Target target = post(createPost(author, "Idempotent", "body"));
        int start = scoreOf(target);

        Outcome first = vote(voter.token(), target, 1);
        Outcome second = vote(voter.token(), target, 1);
        assertThat(scoreIn(first)).isEqualTo(start + 1);
        assertThat(scoreIn(second)).isEqualTo(start + 1);
        assertThat(rowsFor(target)).isEqualTo(1);
        assertThat(scoreOf(target)).isEqualTo(start + 1);

        Outcome flipped = vote(voter.token(), target, -1);
        assertThat(scoreIn(flipped)).isEqualTo(start - 1); // 1 -> -1 moves the score by -2
        assertThat(storedVote(voter.id(), target)).isEqualTo(-1);

        Outcome removed = vote(voter.token(), target, 0);
        assertThat(scoreIn(removed)).isEqualTo(start);     // back to where it began
        assertThat(myVoteIn(removed)).isZero();
        assertThat(rowsFor(target)).isZero();
        assertThat(scoreOf(target)).isEqualTo(start);
    }

    /** Documented behavior: voting on your own post is allowed. */
    @Test
    void anAuthorMayVoteOnTheirOwnPost() throws Exception {
        Session author = registerAndLogin();
        Target target = post(createPost(author, "Mine", "body"));

        Outcome outcome = vote(author.token(), target, 1);

        assertThat(outcome.status()).isEqualTo(200);
        assertThat(scoreIn(outcome)).isEqualTo(1);
    }

    // ---- F. a post and a comment with the same numeric id do not collide ---------------------

    @Test
    void aPostAndACommentWithTheSameIdKeepSeparateVotes() throws Exception {
        Session author = registerAndLogin();
        Session voter = registerAndLogin();
        long sharedId = 777_000_001L;
        jdbc.sql("INSERT INTO posts (id, community_id, author_id, title, body, created_at) "
                        + "SELECT :id, id, :a, 'same id', 'body', UTC_TIMESTAMP(3) FROM communities LIMIT 1")
                .param("id", sharedId).param("a", author.id()).update();
        jdbc.sql("INSERT INTO comments (id, post_id, parent_id, author_id, body, created_at) "
                        + "VALUES (:id, :id, NULL, :a, 'same id', UTC_TIMESTAMP(3))")
                .param("id", sharedId).param("a", author.id()).update();
        Target thePost = post(sharedId);
        Target theComment = comment(sharedId);

        assertThat(scoreIn(vote(voter.token(), thePost, 1))).isEqualTo(1);
        assertThat(scoreOf(theComment)).as("the comment is untouched by a post vote").isZero();
        assertThat(storedVote(voter.id(), theComment)).isNull();

        assertThat(scoreIn(vote(voter.token(), theComment, -1))).isEqualTo(-1);
        assertThat(scoreOf(thePost)).as("the post is untouched by a comment vote").isEqualTo(1);
        assertThat(storedVote(voter.id(), thePost)).isEqualTo(1);
        assertThat(storedVote(voter.id(), theComment)).isEqualTo(-1);

        vote(voter.token(), thePost, 0);
        assertThat(storedVote(voter.id(), thePost)).isNull();
        assertThat(storedVote(voter.id(), theComment)).as("removing the post vote keeps the comment vote").isEqualTo(-1);
        assertThat(scoreOf(theComment)).isEqualTo(-1);
        VoteInvariant.assertHolds(jdbc, List.of(sharedId), List.of(sharedId));
    }

    // ---- G. lean: 401, 404, 400 ---------------------------------------------------------------

    @Test
    void votingWithoutATokenIs401() throws Exception {
        putVote(null, post(1), 1).andExpect(status().isUnauthorized());
        putVote(null, comment(1), 1).andExpect(status().isUnauthorized());
    }

    @Test
    void anUnknownTargetIs404AndLeavesNoVoteRow() throws Exception {
        Session voter = registerAndLogin();
        int before = count("SELECT COUNT(*) FROM votes");

        putVote(voter.token(), post(987_654_321L), 1)
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("Post not found."));
        putVote(voter.token(), comment(987_654_321L), -1)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Comment not found."));

        assertThat(count("SELECT COUNT(*) FROM votes")).isEqualTo(before);
    }

    @ParameterizedTest(name = "body {0} is a 400")
    @ValueSource(strings = {
            "{\"value\":2}", "{\"value\":-2}", "{\"value\":100}", "{\"value\":1.5}", "{\"value\":1.0}",
            "{\"value\":\"1\"}", "{\"value\":\"up\"}", "{\"value\":true}", "{\"value\":null}", "{\"value\":[1]}",
            "{}", "{\"vote\":1}", "[]", "null", "not json", ""})
    void anInvalidValueIs400AndStoresNothing(String rawBody) throws Exception {
        Session author = registerAndLogin();
        Session voter = registerAndLogin();
        Target target = post(createPost(author, "Invalid vote bodies", "body"));

        putVote(voter.token(), target, rawBody)
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        assertThat(rowsFor(target)).isZero();
        assertThat(scoreOf(target)).isZero();
    }

    @Test
    void anInvalidValueNamesTheValueField() throws Exception {
        Session author = registerAndLogin();
        Target target = post(createPost(author, "Field name", "body"));

        putVote(author.token(), target, "{\"value\":7}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Invalid request"))
                .andExpect(jsonPath("$.errors[0].field").value("value"));
    }
}
