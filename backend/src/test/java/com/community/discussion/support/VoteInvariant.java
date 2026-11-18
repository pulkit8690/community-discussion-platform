package com.community.discussion.support;

import org.springframework.jdbc.core.simple.JdbcClient;

import java.util.Collection;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The core vote invariant, reusable by any test that moves scores: for every given target, over the votes table,
 * <pre>
 *   score == COALESCE(SUM(votes.value), 0)
 *   upvotes   == number of votes with value  1
 *   downvotes == number of votes with value -1
 *   score == upvotes - downvotes
 * </pre>
 * Scoped to the ids passed in, because other tests set scores directly with SQL (to test ordering) and would trip a
 * database-wide check.
 */
public final class VoteInvariant {

    private VoteInvariant() {
    }

    public static void assertHolds(JdbcClient jdbc, Collection<Long> postIds, Collection<Long> commentIds) {
        assertThat(mismatches(jdbc, "posts", "POST", postIds)).as("posts whose score or up/down counts disagree with the votes table").isEmpty();
        assertThat(mismatches(jdbc, "comments", "COMMENT", commentIds)).as("comments whose score or up/down counts disagree with the votes table").isEmpty();
    }

    /** One line per violating target. Empty means the invariant holds. */
    public static List<String> mismatches(JdbcClient jdbc, String table, String targetType, Collection<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("SELECT t.id, t.score, t.upvotes, t.downvotes, COALESCE(SUM(v.value), 0) AS vote_sum, "
                        + "COALESCE(SUM(v.value = 1), 0) AS ups, COALESCE(SUM(v.value = -1), 0) AS downs FROM " + table + " t "
                        + "LEFT JOIN votes v ON v.target_type = :type AND v.target_id = t.id "
                        + "WHERE t.id IN (:ids) GROUP BY t.id, t.score, t.upvotes, t.downvotes "
                        + "HAVING t.score <> COALESCE(SUM(v.value), 0) OR t.upvotes <> COALESCE(SUM(v.value = 1), 0) "
                        + "OR t.downvotes <> COALESCE(SUM(v.value = -1), 0) OR t.score <> t.upvotes - t.downvotes")
                .param("type", targetType).param("ids", ids)
                .query((rs, n) -> targetType + " " + rs.getLong("id") + ": score=" + rs.getInt("score") + " up=" + rs.getInt("upvotes")
                        + " down=" + rs.getInt("downvotes") + " but the votes table says sum=" + rs.getLong("vote_sum")
                        + " up=" + rs.getLong("ups") + " down=" + rs.getLong("downs"))
                .list();
    }
}
