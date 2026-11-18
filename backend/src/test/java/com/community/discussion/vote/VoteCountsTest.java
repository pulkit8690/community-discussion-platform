package com.community.discussion.vote;

import com.community.discussion.support.AbstractVoteTest;
import com.community.discussion.support.VoteInvariant;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * NEVER CUT: the up and down counts. score, upvotes and downvotes change in ONE atomic UPDATE, so after any sequence of votes
 * score = upvotes - downvotes = SUM(votes.value) and the counts match the votes table. Every one of the nine transitions is walked here;
 * the mixed storm in VoteConcurrencyTest runs the same (extended) invariant under parallel load.
 */
class VoteCountsTest extends AbstractVoteTest {

    private int[] counts(Target target) {
        return jdbc.sql("SELECT upvotes, downvotes, score FROM " + target.urlSegment() + " WHERE id = :id").param("id", target.id())
                .query((rs, n) -> new int[]{rs.getInt("upvotes"), rs.getInt("downvotes"), rs.getInt("score")}).single();
    }

    @Test
    void everyTransitionMovesTheCountsAndTheScoreTogether() throws Exception {
        Session author = registerAndLogin();
        Session voter = registerAndLogin();
        long postId = createPost(author, "Counts", "body");
        long commentId = addComment(author, postId, "comment");
        for (Target target : List.of(post(postId), comment(commentId))) {
            // from, to, expected [up, down, score] afterwards (cumulative from none)
            int[][] steps = {
                    {1, 1, 0, 1},   // none -> 1
                    {1, 1, 0, 1},   // 1 -> 1 (nothing)
                    {-1, 0, 1, -1}, // 1 -> -1
                    {-1, 0, 1, -1}, // -1 -> -1 (nothing)
                    {0, 0, 0, 0},   // -1 -> 0
                    {0, 0, 0, 0},   // none -> 0 (nothing)
                    {-1, 0, 1, -1}, // none -> -1
                    {1, 1, 0, 1},   // -1 -> 1
                    {0, 0, 0, 0},   // 1 -> 0
            };
            for (int[] step : steps) {
                assertThat(vote(voter.token(), target, step[0]).status()).isEqualTo(200);
                assertThat(counts(target)).as(target.type() + " after voting " + step[0]).containsExactly(step[1], step[2], step[3]);
            }
        }
        VoteInvariant.assertHolds(jdbc, List.of(postId), List.of(commentId));
    }

    @Test
    void severalUsersAddUpAndTheInvariantHolds() throws Exception {
        Session author = registerAndLogin();
        List<Session> users = sessions(6);
        long postId = createPost(author, "Many voters", "body");
        int[] values = {1, 1, 1, -1, -1, 0};
        for (int i = 0; i < users.size(); i++) {
            vote(users.get(i).token(), post(postId), values[i]);
        }
        assertThat(counts(post(postId))).containsExactly(3, 2, 1);
        vote(users.get(0).token(), post(postId), -1); // 1 -> -1
        assertThat(counts(post(postId))).containsExactly(2, 3, -1);
        VoteInvariant.assertHolds(jdbc, List.of(postId), List.of());
    }

    @Test
    void theBackfillOfMigrationV11MatchesTheVotesTableForExistingRows() throws Exception {
        // a post voted through the API already has matching counts; resetting the columns and re-running the backfill statement gives the same numbers
        Session author = registerAndLogin();
        List<Session> users = sessions(4);
        long postId = createPost(author, "Backfill", "body");
        vote(users.get(0).token(), post(postId), 1);
        vote(users.get(1).token(), post(postId), 1);
        vote(users.get(2).token(), post(postId), -1);
        jdbc.sql("UPDATE posts SET upvotes = 0, downvotes = 0 WHERE id = :id").param("id", postId).update();
        jdbc.sql("""
                        UPDATE posts p
                        SET p.upvotes   = (SELECT COUNT(*) FROM votes v WHERE v.target_type = 'POST' AND v.target_id = p.id AND v.value = 1),
                            p.downvotes = (SELECT COUNT(*) FROM votes v WHERE v.target_type = 'POST' AND v.target_id = p.id AND v.value = -1)
                        WHERE p.id = :id""").param("id", postId).update();
        assertThat(counts(post(postId))).containsExactly(2, 1, 1);
    }
}
