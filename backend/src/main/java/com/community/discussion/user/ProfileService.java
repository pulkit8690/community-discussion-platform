package com.community.discussion.user;

import com.community.discussion.common.ResourceNotFoundException;
import com.community.discussion.post.PostVisibility;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * Public profiles. <b>Karma</b> is the sum of the scores of the user's live posts and live comments, computed on read, counting
 * ONLY content in PUBLIC communities that still exist (a deleted or removed item counts for nothing, and activity in private
 * communities never leaks through a number). The post and comment lists are filtered for the VIEWER through the same visibility
 * predicate as everything else: a member of a private community sees that user's posts there, nobody else does.
 */
@Service
public class ProfileService {

    public record Profile(String username, Instant createdAt, long postKarma, long commentKarma, long totalKarma) {
    }

    public record UserPost(long id, String title, String bodyPreview, int score, String communitySlug, Instant createdAt, long commentCount) {
    }

    public record UserComment(long id, long postId, String postTitle, String preview, int score, String communitySlug, Instant createdAt) {
    }

    public record Page<T>(List<T> items, int page, int size, boolean hasNext) {
    }

    private final JdbcClient jdbc;

    public ProfileService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Profile profile(String username) {
        record Row(long id, String name, Instant createdAt) {
        }
        Row user = jdbc.sql("SELECT id, username, created_at FROM users WHERE username = :u").param("u", username)
                .query((rs, n) -> new Row(rs.getLong("id"), rs.getString("username"),
                        rs.getObject("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC)))
                .optional().orElseThrow(() -> new ResourceNotFoundException("User not found."));
        long posts = jdbc.sql("""
                        SELECT COALESCE(SUM(p.score), 0) FROM posts p JOIN communities c ON c.id = p.community_id
                        WHERE p.author_id = :id AND p.deleted_at IS NULL AND p.removed_at IS NULL
                          AND c.deleted_at IS NULL AND c.visibility = 'PUBLIC'""")
                .param("id", user.id()).query(Long.class).single();
        long comments = jdbc.sql("""
                        SELECT COALESCE(SUM(cm.score), 0) FROM comments cm JOIN posts p ON p.id = cm.post_id
                        JOIN communities c ON c.id = p.community_id
                        WHERE cm.author_id = :id AND cm.deleted_at IS NULL AND cm.removed_at IS NULL
                          AND c.deleted_at IS NULL AND c.visibility = 'PUBLIC'""")
                .param("id", user.id()).query(Long.class).single();
        return new Profile(user.name(), user.createdAt(), posts, comments, posts + comments);
    }

    public Page<UserPost> posts(String username, Long viewerId, int page, int size) {
        long userId = idOf(username);
        List<UserPost> rows = jdbc.sql("""
                        SELECT p.id, p.title, LEFT(p.body, 200) AS preview, p.score, c.slug, p.created_at,
                               (SELECT COUNT(*) FROM comments x WHERE x.post_id = p.id AND x.deleted_at IS NULL AND x.removed_at IS NULL) AS comments
                        FROM posts p JOIN communities c ON c.id = p.community_id
                        WHERE p.author_id = :author AND {WHERE}

                        ORDER BY p.created_at DESC, p.id DESC LIMIT :limit OFFSET :offset""".replace("{WHERE}", PostVisibility.where()))
                .param("author", userId).param("viewer", PostVisibility.viewerParam(viewerId))
                .param("limit", size + 1).param("offset", (long) page * size)
                .query((rs, n) -> new UserPost(rs.getLong("id"), rs.getString("title"), rs.getString("preview"), rs.getInt("score"),
                        rs.getString("slug"), rs.getObject("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC), rs.getLong("comments")))
                .list();
        boolean hasNext = rows.size() > size;
        return new Page<>(hasNext ? rows.subList(0, size) : rows, page, size, hasNext);
    }

    public Page<UserComment> comments(String username, Long viewerId, int page, int size) {
        long userId = idOf(username);
        List<UserComment> rows = jdbc.sql("""
                        SELECT cm.id, cm.post_id, p.title, LEFT(cm.body, 200) AS preview, cm.score, c.slug, cm.created_at
                        FROM comments cm JOIN posts p ON p.id = cm.post_id JOIN communities c ON c.id = p.community_id
                        WHERE cm.author_id = :author AND cm.deleted_at IS NULL AND cm.removed_at IS NULL AND {WHERE}

                        ORDER BY cm.created_at DESC, cm.id DESC LIMIT :limit OFFSET :offset""".replace("{WHERE}", PostVisibility.where()))
                .param("author", userId).param("viewer", PostVisibility.viewerParam(viewerId))
                .param("limit", size + 1).param("offset", (long) page * size)
                .query((rs, n) -> new UserComment(rs.getLong("id"), rs.getLong("post_id"), rs.getString("title"), rs.getString("preview"),
                        rs.getInt("score"), rs.getString("slug"), rs.getObject("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC)))
                .list();
        boolean hasNext = rows.size() > size;
        return new Page<>(hasNext ? rows.subList(0, size) : rows, page, size, hasNext);
    }

    private long idOf(String username) {
        return jdbc.sql("SELECT id FROM users WHERE username = :u").param("u", username).query(Long.class).optional()
                .orElseThrow(() -> new ResourceNotFoundException("User not found."));
    }
}
