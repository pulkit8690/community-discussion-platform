package com.community.discussion.support;

import org.springframework.jdbc.core.simple.JdbcClient;

import java.util.Collection;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The core vote invariant, reusable by any test that moves scores: for every given target,
 * {@code score == COALESCE(SUM(votes.value), 0)} over the votes table. Scoped to the ids passed in, because other
 * tests set scores directly with SQL (to test ordering) and would trip a database-wide check.
 */
public final class VoteInvariant {

    private VoteInvariant() {
    }

    public static void assertHolds(JdbcClient jdbc, Collection<Long> postIds, Collection<Long> commentIds) {
        assertThat(mismatches(jdbc, "posts", "POST", postIds)).as("posts whose score != SUM(votes)").isEmpty();
        assertThat(mismatches(jdbc, "comments", "COMMENT", commentIds)).as("comments whose score != SUM(votes)").isEmpty();
    }

    /** One line per violating target: id, score and the vote sum. Empty means the invariant holds. */
    public static List<String> mismatches(JdbcClient jdbc, String table, String targetType, Collection<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("SELECT t.id, t.score, COALESCE(SUM(v.value), 0) AS vote_sum FROM " + table + " t "
                        + "LEFT JOIN votes v ON v.target_type = :type AND v.target_id = t.id "
                        + "WHERE t.id IN (:ids) GROUP BY t.id, t.score HAVING t.score <> COALESCE(SUM(v.value), 0)")
                .param("type", targetType).param("ids", ids)
                .query((rs, n) -> targetType + " " + rs.getLong("id") + ": score=" + rs.getInt("score")
                        + " but SUM(votes)=" + rs.getLong("vote_sum"))
                .list();
    }
}
