package com.community.discussion.comment;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Loads every comment of a post in ONE query, so the thread never costs a query per comment. */
@Component
public class ThreadQuery {

    /**
     * At most this many top-level comments are returned (best first); replies are returned for those only.
     * Comments past the cap are simply not shown: there is no paging in the MVP.
     */
    public static final int MAX_TOP_LEVEL_COMMENTS = 200;

    /**
     * The CTE picks the capped top-level ids in their final order (the sort key, then created_at ASC, id ASC); the outer
     * query returns those comments and every reply to them, replies sorted by the same key. The outer ORDER BY lists
     * top-level rows first, in the CTE order, then the replies; Java only groups them by parent.
     */
    static String sql(CommentSort sort) {
        return "WITH capped AS (\n"
                + "    SELECT x.id FROM comments x\n"
                + "    WHERE x.post_id = :postId AND x.parent_id IS NULL\n"
                + "    ORDER BY " + sort.key("x") + " DESC, x.created_at ASC, x.id ASC\n"
                + "    LIMIT :cap\n"
                + ")\n"
                + "SELECT c.id, c.post_id, c.parent_id, c.author_id, u.username AS author_name, c.body, c.score, c.created_at,\n"
                + "       c.deleted_at, c.removed_at, c.edited_at\n"
                + "FROM comments c\n"
                + "LEFT JOIN users u ON u.id = c.author_id\n"
                + "WHERE c.post_id = :postId\n"
                + "  AND (c.id IN (SELECT id FROM capped) OR c.parent_id IN (SELECT id FROM capped))\n"
                + "ORDER BY c.parent_id IS NOT NULL, " + sort.key("c") + " DESC, c.created_at ASC, c.id ASC";
    }

    private final JdbcClient jdbc;

    public ThreadQuery(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<ThreadComment> load(long postId, CommentSort sort) {
        List<CommentResponse> rows = jdbc.sql(sql(sort))
                .param("postId", postId)
                .param("cap", MAX_TOP_LEVEL_COMMENTS)
                .query(ThreadQuery::map)
                .list();

        Map<Long, List<CommentResponse>> repliesByParent = new LinkedHashMap<>();
        for (CommentResponse row : rows) {
            if (row.parentId() != null) {
                repliesByParent.computeIfAbsent(row.parentId(), k -> new ArrayList<>()).add(row);
            }
        }
        return rows.stream()
                .filter(row -> row.parentId() == null)
                .map(row -> new ThreadComment(row.id(), row.postId(), row.authorId(), row.authorName(), row.body(), row.score(),
                        row.createdAt(), row.deleted(), row.removed(), row.editedAt(), null, repliesByParent.getOrDefault(row.id(), List.of())))
                .toList();
    }

    private static Instant editedAtOf(ResultSet rs) throws SQLException {
        LocalDateTime edited = rs.getObject("edited_at", LocalDateTime.class);
        return edited == null ? null : edited.toInstant(ZoneOffset.UTC);
    }

    private static CommentResponse map(ResultSet rs, int rowNum) throws SQLException {
        long parent = rs.getLong("parent_id");
        Long parentId = rs.wasNull() ? null : parent;
        // the connection's session zone is forced to UTC (application.yml), so the DATETIME is a UTC instant
        Instant createdAt = rs.getObject("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC);
        // a deleted comment is masked here too: its text and author never leave this method
        return CommentResponse.of(rs.getLong("id"), rs.getLong("post_id"), parentId, rs.getLong("author_id"),
                rs.getString("author_name"), rs.getString("body"), rs.getInt("score"), createdAt,
                rs.getObject("deleted_at") != null, rs.getObject("removed_at") != null, editedAtOf(rs));
    }
}
