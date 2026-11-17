package com.community.discussion.vote;

import com.community.discussion.support.AbstractVoteTest;
import com.community.discussion.support.VoteInvariant;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Callable;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The never-cut core. Real threads, real MySQL, requests released together. No retries anywhere: every response
 * must be a 200 (a deadlock would surface as a 500 and fail these tests), and the invariant
 * score == SUM(votes) must hold afterwards.
 */
class VoteConcurrencyTest extends AbstractVoteTest {

    /** C. The same user fires 20 identical PUTs at once: all 200, one row, score 1. */
    @Test
    void twentyParallelUpvotesFromOneUserCountOnce() throws Exception {
        Session author = registerAndLogin();
        Session voter = registerAndLogin();
        Target target = post(createPost(author, "Same user storm", "body"));

        List<Callable<Outcome>> tasks = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            tasks.add(() -> vote(voter.token(), target, 1));
        }
        List<Outcome> outcomes = inParallel(tasks);

        assertThat(outcomes).extracting(Outcome::status).containsOnly(200);
        assertThat(outcomes).extracting(AbstractVoteTest::scoreIn).containsOnly(1);
        assertThat(rowsFor(target)).isEqualTo(1);
        assertThat(storedVote(voter.id(), target)).isEqualTo(1);
        assertThat(scoreOf(target)).isEqualTo(1);
        VoteInvariant.assertHolds(jdbc, List.of(target.id()), List.of());
    }

    /** D. Twenty different users upvote one post at once: 20 rows, score 20. */
    @Test
    void twentyUsersUpvotingTheSamePostAtOnceGiveScoreTwenty() throws Exception {
        Session author = registerAndLogin();
        Target target = post(createPost(author, "Many users storm", "body"));
        List<Session> voters = sessions(20);

        List<Callable<Outcome>> tasks = new ArrayList<>();
        for (Session voter : voters) {
            tasks.add(() -> vote(voter.token(), target, 1));
        }
        List<Outcome> outcomes = inParallel(tasks);

        assertThat(outcomes).extracting(Outcome::status).containsOnly(200);
        assertThat(rowsFor(target)).isEqualTo(20);
        assertThat(scoreOf(target)).isEqualTo(20);
        // each response reflects a serialized state, so the 20 returned scores are exactly 1..20
        assertThat(outcomes).extracting(AbstractVoteTest::scoreIn)
                .containsExactlyInAnyOrder(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20);
        VoteInvariant.assertHolds(jdbc, List.of(target.id()), List.of());
    }

    /**
     * E. A mixed storm: 8 users, two threads per user (so the same user also races with themselves), random
     * 1 / -1 / 0 PUTs across 3 posts and 2 comments, all at once. Votes on different targets are not serialized
     * by the target lock, and most vote rows do not exist yet, which is exactly the gap-lock deadlock scenario.
     */
    @Test
    void aMixedStormKeepsEveryScoreEqualToTheSumOfItsVotes() throws Exception {
        Session author = registerAndLogin();
        List<Session> users = sessions(8);
        long p1 = createPost(author, "Storm 1", "body");
        long p2 = createPost(author, "Storm 2", "body");
        long p3 = createPost(author, "Storm 3", "body");
        long c1 = addComment(author, p1, "storm comment 1");
        long c2 = addComment(author, p2, "storm comment 2");
        List<Target> targets = List.of(post(p1), post(p2), post(p3), comment(c1), comment(c2));
        int[] values = {1, -1, 0};

        List<Callable<List<Outcome>>> tasks = new ArrayList<>();
        for (int u = 0; u < users.size(); u++) {
            for (int thread = 0; thread < 2; thread++) {
                Session user = users.get(u);
                Random random = new Random(1_000L * u + thread); // reproducible per thread
                tasks.add(() -> {
                    List<Outcome> done = new ArrayList<>();
                    for (int i = 0; i < 40; i++) {
                        Target target = targets.get(random.nextInt(targets.size()));
                        done.add(vote(user.token(), target, values[random.nextInt(values.length)]));
                    }
                    return done;
                });
            }
        }
        List<Outcome> all = inParallel(tasks).stream().flatMap(List::stream).toList();

        assertThat(all).hasSize(8 * 2 * 40);
        assertThat(all).extracting(Outcome::status).as("no deadlock / 5xx / anything but 200").containsOnly(200);
        VoteInvariant.assertHolds(jdbc, List.of(p1, p2, p3), List.of(c1, c2));
        // the storm really voted: some rows exist and only 1 / -1 are ever stored
        assertThat(count("SELECT COUNT(*) FROM votes WHERE value NOT IN (1, -1)")).isZero();
        assertThat(targets.stream().mapToInt(this::rowsFor).sum()).isPositive();
    }
}
