package com.community.discussion.vote;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/** Reads one user's votes for a whole thread in ONE query, so a thread page never costs a query per comment. */
@Component
public class MyVotes {

    /** The user's votes: 0 means "no vote" for any target that is not in the maps. */
    public record ForThread(int post, Map<Long, Integer> comments) {
        public int onComment(long commentId) {
            return comments.getOrDefault(commentId, 0);
        }
    }

    private final JdbcClient jdbc;

    public MyVotes(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * One indexed query over the primary key (user_id, target_type, target_id): the user's vote on the post and on
     * the given comment ids (top-level comments and replies alike).
     */
    public ForThread load(long userId, long postId, Collection<Long> commentIds) {
        String commentBranch = commentIds.isEmpty() ? "" : " OR (target_type = 'COMMENT' AND target_id IN (:commentIds))";
        var statement = jdbc.sql("SELECT target_type, target_id, value FROM votes WHERE user_id = :user "
                        + "AND ((target_type = 'POST' AND target_id = :post)" + commentBranch + ")")
                .param("user", userId).param("post", postId);
        if (!commentIds.isEmpty()) {
            statement = statement.param("commentIds", commentIds);
        }
        int postVote = 0;
        Map<Long, Integer> comments = new HashMap<>();
        for (var row : statement.query((rs, n) -> new Object[]{rs.getString("target_type"), rs.getLong("target_id"),
                rs.getInt("value")}).list()) {
            if ("POST".equals(row[0])) {
                postVote = (Integer) row[2];
            } else {
                comments.put((Long) row[1], (Integer) row[2]);
            }
        }
        return new ForThread(postVote, comments);
    }
}
