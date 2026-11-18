package com.community.discussion.library;

import com.community.discussion.common.BadInputException;
import com.community.discussion.common.ResourceNotFoundException;
import com.community.discussion.post.PostVisibility;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A user's own saved items and hidden posts. Both are per-user preferences (never shown to anyone else) and both are
 * idempotent: saving twice or unsaving something not saved changes nothing. You can only save or hide what you may read
 * (a private post you cannot see is a 404, a deleted or removed one too). Hidden posts stay in the shared, cached feed: the
 * client filters them out (see README: the trade-off of a per-user preference on a community-wide cache).
 */
@Service
public class LibraryService {

    public static final int MAX_STATE_IDS = 50;

    public enum Kind {
        POST, COMMENT
    }

    /** One saved post or comment. For a comment, {@code postId} and {@code title} are those of the post it is in. */
    public record SavedItem(Kind type, Instant savedAt, long id, long postId, String title, String preview, int score,
                            String communitySlug, String authorName, Instant createdAt, long commentCount) {
    }

    public record SavedPage(List<SavedItem> items, int page, int size, boolean hasNext) {
    }

    public record PostState(int myVote, boolean saved, boolean hidden) {
    }

    private static final String POST_READABLE = "SELECT 1 FROM posts p JOIN communities c ON c.id = p.community_id WHERE p.id = :id AND ";
    private static final String COMMENT_READABLE = "SELECT 1 FROM comments cm JOIN posts p ON p.id = cm.post_id JOIN communities c ON c.id = p.community_id "
            + "WHERE cm.id = :id AND cm.deleted_at IS NULL AND cm.removed_at IS NULL AND ";

    private final JdbcClient jdbc;
    private final Clock clock;

    public LibraryService(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public void save(Kind kind, long targetId, long userId) {
        requireReadable(kind, targetId, userId);
        jdbc.sql("""
                        INSERT INTO saved_items (user_id, target_type, target_id, created_at) VALUES (:u, :type, :id, :now)
                        ON DUPLICATE KEY UPDATE user_id = user_id""")
                .param("u", userId).param("type", kind.name()).param("id", targetId).param("now", now()).update();
    }

    public void unsave(Kind kind, long targetId, long userId) {
        jdbc.sql("DELETE FROM saved_items WHERE user_id = :u AND target_type = :type AND target_id = :id")
                .param("u", userId).param("type", kind.name()).param("id", targetId).update();
    }

    public void hide(long postId, long userId) {
        requireReadable(Kind.POST, postId, userId);
        jdbc.sql("""
                        INSERT INTO hidden_posts (user_id, post_id, created_at) VALUES (:u, :id, :now)
                        ON DUPLICATE KEY UPDATE user_id = user_id""")
                .param("u", userId).param("id", postId).param("now", now()).update();
    }

    public void unhide(long postId, long userId) {
        jdbc.sql("DELETE FROM hidden_posts WHERE user_id = :u AND post_id = :id").param("u", userId).param("id", postId).update();
    }

    /** Newest saved first, only what the user may still read (deleted, removed or no-longer-visible items are skipped, so a page can be shorter than {@code size}). */
    public SavedPage saved(long userId, int page, int size) {
        String where = PostVisibility.where();
        List<SavedItem> rows = jdbc.sql("""
                        SELECT 'POST' AS type, s.created_at AS saved_at, p.id AS id, p.id AS post_id, p.title AS title,
                               LEFT(p.body, 200) AS preview, p.score AS score, c.slug AS slug, u.username AS author,
                               p.created_at AS created,
                               (SELECT COUNT(*) FROM comments x WHERE x.post_id = p.id AND x.deleted_at IS NULL AND x.removed_at IS NULL) AS comments
                        FROM saved_items s
                        JOIN posts p ON s.target_type = 'POST' AND p.id = s.target_id
                        JOIN communities c ON c.id = p.community_id
                        JOIN users u ON u.id = p.author_id
                        WHERE s.user_id = :u AND {WHERE}

                        UNION ALL
                        SELECT 'COMMENT', s.created_at, cm.id, p.id, p.title, LEFT(cm.body, 200), cm.score, c.slug, u.username, cm.created_at, 0
                        FROM saved_items s
                        JOIN comments cm ON s.target_type = 'COMMENT' AND cm.id = s.target_id
                        JOIN posts p ON p.id = cm.post_id
                        JOIN communities c ON c.id = p.community_id
                        JOIN users u ON u.id = cm.author_id
                        WHERE s.user_id = :u AND cm.deleted_at IS NULL AND cm.removed_at IS NULL AND {WHERE}

                        ORDER BY saved_at DESC, id DESC LIMIT :limit OFFSET :offset""".replace("{WHERE}", where))
                .param("u", userId).param("viewer", userId).param("limit", size + 1).param("offset", (long) page * size)
                .query((rs, n) -> new SavedItem(Kind.valueOf(rs.getString("type")),
                        rs.getObject("saved_at", LocalDateTime.class).toInstant(ZoneOffset.UTC), rs.getLong("id"), rs.getLong("post_id"),
                        rs.getString("title"), rs.getString("preview"), rs.getInt("score"), rs.getString("slug"), rs.getString("author"),
                        rs.getObject("created", LocalDateTime.class).toInstant(ZoneOffset.UTC), rs.getLong("comments")))
                .list();
        boolean hasNext = rows.size() > size;
        return new SavedPage(hasNext ? rows.subList(0, size) : rows, page, size, hasNext);
    }

    /**
     * My vote, saved and hidden state for up to 50 posts at once (what the feed needs after each page load). Ids the caller cannot
     * access (unknown, deleted, removed, private) are silently left out, so the answer never confirms that such a post exists.
     */
    public Map<Long, PostState> postStates(long userId, List<Long> requested) {
        Set<Long> ids = new LinkedHashSet<>(requested);
        if (ids.isEmpty()) {
            throw new BadInputException("ids", "must list at least one post id");
        }
        if (ids.size() > MAX_STATE_IDS) {
            throw new BadInputException("ids", "must list at most " + MAX_STATE_IDS + " post ids");
        }
        Set<Long> accessible = new LinkedHashSet<>(jdbc.sql("SELECT p.id FROM posts p JOIN communities c ON c.id = p.community_id WHERE p.id IN (:ids) AND " + PostVisibility.where())
                .param("ids", ids).param("viewer", userId).query(Long.class).list());
        Map<Long, PostState> result = new LinkedHashMap<>();
        if (accessible.isEmpty()) {
            return result;
        }
        Map<Long, Integer> votes = new HashMap<>();
        jdbc.sql("SELECT target_id, value FROM votes WHERE user_id = :u AND target_type = 'POST' AND target_id IN (:ids)")
                .param("u", userId).param("ids", accessible).query((rs, n) -> votes.put(rs.getLong("target_id"), rs.getInt("value"))).list();
        Set<Long> saved = idsOf("SELECT target_id FROM saved_items WHERE user_id = :u AND target_type = 'POST' AND target_id IN (:ids)", userId, accessible);
        Set<Long> hidden = idsOf("SELECT post_id FROM hidden_posts WHERE user_id = :u AND post_id IN (:ids)", userId, accessible);
        for (Long id : ids) { // in the order asked
            if (accessible.contains(id)) {
                result.put(id, new PostState(votes.getOrDefault(id, 0), saved.contains(id), hidden.contains(id)));
            }
        }
        return result;
    }

    private Set<Long> idsOf(String sql, long userId, Collection<Long> ids) {
        return new LinkedHashSet<>(jdbc.sql(sql).param("u", userId).param("ids", ids).query(Long.class).list());
    }

    private void requireReadable(Kind kind, long id, long userId) {
        boolean readable = jdbc.sql((kind == Kind.POST ? POST_READABLE : COMMENT_READABLE) + PostVisibility.where())
                .param("id", id).param("viewer", userId).query(Integer.class).optional().isPresent();
        if (!readable) {
            throw new ResourceNotFoundException(kind == Kind.POST ? "Post not found." : "Comment not found.");
        }
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}
