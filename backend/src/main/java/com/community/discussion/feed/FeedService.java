package com.community.discussion.feed;

import com.community.discussion.common.ResourceNotFoundException;
import com.community.discussion.community.Community;
import com.community.discussion.community.CommunityAccess;
import com.community.discussion.community.CommunityRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

@Service
public class FeedService {

    /**
     * The hot ranking is computed at query time (plan section 3), never stored:
     * {@code score / (age_hours + 2) ^ 1.5}, with the age taken in fractional hours (seconds / 3600.0) so two posts
     * ten minutes apart rank differently. {@code :now} is a bound parameter from the app's UTC Clock, never NOW().
     * GREATEST(..., 0) clamps a future-dated post to age 0: a negative age could push the POW() base to 2 - x and
     * below, where a fractional power is NULL or an error.
     *
     * <p>The inner query is exactly the ranking, window and page. The outer query adds the comment count for the
     * (at most size + 1) rows that survived the LIMIT only, through idx_comments_post_parent_created, and sorts those
     * few rows again by the same rank because a derived table does not promise to keep its order.
     * LEFT(body, 200) is in the inner query so a full TEXT body is never carried past it.
     */
    private static final String SQL = """
            SELECT p.id, p.title, p.body_preview, p.score, p.author_id, u.username AS author_name, p.community_id,
                   p.created_at,
                   (SELECT COUNT(*) FROM comments c WHERE c.post_id = p.id AND c.deleted_at IS NULL AND c.removed_at IS NULL) AS comment_count
            FROM (
                SELECT id, title, LEFT(body, 200) AS body_preview, score, author_id, community_id, created_at,
                       score / POW(GREATEST(TIMESTAMPDIFF(SECOND, created_at, :now), 0) / 3600.0 + 2, 1.5) AS hot
                FROM posts
                WHERE community_id = :cid AND created_at > :now - INTERVAL 7 DAY AND deleted_at IS NULL AND removed_at IS NULL
                ORDER BY score / POW(GREATEST(TIMESTAMPDIFF(SECOND, created_at, :now), 0) / 3600.0 + 2, 1.5) DESC, id DESC
                LIMIT :limit OFFSET :offset
            ) p
            JOIN users u ON u.id = p.author_id
            ORDER BY p.hot DESC, p.id DESC""";

    private final JdbcClient jdbc;
    private final CommunityRepository communities;
    private final CommunityAccess access;
    private final Clock clock;
    private final FeedCache cache;
    private final Counter cacheHits;
    private final Counter cacheMisses;

    public FeedService(JdbcClient jdbc, CommunityRepository communities, CommunityAccess access, Clock clock, FeedCache cache,
                       MeterRegistry meters) {
        this.jdbc = jdbc;
        this.communities = communities;
        this.access = access;
        this.clock = clock;
        this.cache = cache;
        this.cacheHits = meters.counter("feed_cache_hit");
        this.cacheMisses = meters.counter("feed_cache_miss");
    }

    public FeedResponse feed(String slug, int page, int size, Long viewerId) {
        Community community = communities.findBySlug(slug)
                .filter(c -> !c.isDeleted()) // a deleted community is 404, checked before any cache read
                .orElseThrow(() -> new ResourceNotFoundException("Community not found."));
        // Authorization BEFORE the cache: the cached page of a private community is shared per community, so it must never be
        // handed to someone who may not read it (a non-member gets a 403 here and never reaches the cache lookup).
        access.requireReadOrPrivate(community, viewerId);

        // Cache-aside, first page at the default size only. Counted per request that is eligible for the cache:
        // a hit, or a miss (including "Redis unavailable", which is read from MySQL like any miss).
        if (!FeedCache.isCacheable(page, size)) {
            return load(community, page, size);
        }
        FeedCache.Lookup lookup = cache.get(community.getId());
        if (lookup.status() == FeedCache.Lookup.Status.HIT) {
            cacheHits.increment();
            return lookup.value();
        }
        cacheMisses.increment();
        FeedResponse fresh = load(community, page, size);
        if (lookup.status() == FeedCache.Lookup.Status.MISS) { // do not pay a second timeout when Redis just failed
            cache.put(community.getId(), fresh);
        }
        return fresh;
    }

    private FeedResponse load(Community community, int page, int size) {
        // the connection's session zone is forced to UTC (application.yml), so a UTC LocalDateTime is exact
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);

        // one extra row tells us whether a next page exists, without a COUNT(*)
        List<FeedItem> rows = jdbc.sql(SQL)
                .param("cid", community.getId())
                .param("now", now)
                .param("limit", size + 1)
                .param("offset", (long) page * size)
                .query(FeedService::map)
                .list();

        boolean hasNext = rows.size() > size;
        return new FeedResponse(hasNext ? rows.subList(0, size) : rows, page, size, hasNext);
    }

    private static FeedItem map(ResultSet rs, int rowNum) throws SQLException {
        Instant createdAt = rs.getObject("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC);
        return new FeedItem(rs.getLong("id"), rs.getString("title"), rs.getString("body_preview"), rs.getInt("score"),
                rs.getLong("author_id"), rs.getString("author_name"), rs.getLong("community_id"), createdAt,
                rs.getLong("comment_count"));
    }
}
