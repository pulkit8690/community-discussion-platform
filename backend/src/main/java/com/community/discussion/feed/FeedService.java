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

    public FeedResponse feed(String slug, int page, int size, Long viewerId, FeedSort sort, FeedPeriod period) {
        Community community = communities.findBySlug(slug)
                .filter(c -> !c.isDeleted()) // a deleted community is 404, checked before any cache read
                .orElseThrow(() -> new ResourceNotFoundException("Community not found."));
        // Authorization BEFORE the cache: the cached page of a private community is shared per community, so it must never be
        // handed to someone who may not read it (a non-member gets a 403 here and never reaches the cache lookup).
        access.requireReadOrPrivate(community, viewerId);

        // Cache-aside, first page at the default size only. Counted per request that is eligible for the cache:
        // a hit, or a miss (including "Redis unavailable", which is read from MySQL like any miss).
        // only the HOT first page at the default size is cached; every other sort, page or size runs its query
        if (sort != FeedSort.HOT || !FeedCache.isCacheable(page, size)) {
            return load(community, page, size, sort, period);
        }
        FeedCache.Lookup lookup = cache.get(community.getId());
        if (lookup.status() == FeedCache.Lookup.Status.HIT) {
            cacheHits.increment();
            return lookup.value();
        }
        cacheMisses.increment();
        FeedResponse fresh = load(community, page, size, sort, period);
        if (lookup.status() == FeedCache.Lookup.Status.MISS) { // do not pay a second timeout when Redis just failed
            cache.put(community.getId(), fresh);
        }
        return fresh;
    }

    /**
     * The inner query is exactly the ranking, window and page, ordered by the sort's key (see FeedSort); the outer query adds
     * the comment count for the (at most size + 1) rows that survived the LIMIT only and sorts those few rows again by the same
     * key, because a derived table does not promise to keep its order. LEFT(body, 200) is in the inner query so a full TEXT
     * body is never carried past it. Deleted and removed posts are never candidates.
     */
    static String sql(FeedSort sort, boolean windowed) {
        return sql(sort, windowed, false);
    }

    /** {@code popular}: every live PUBLIC community instead of one; a private community's posts can never be a candidate. */
    static String sql(FeedSort sort, boolean windowed, boolean popular) {
        return sql(sort, windowed, popular ? POPULAR_SCOPE : "community_id = :cid");
    }

    private static final String POPULAR_SCOPE = "community_id IN (SELECT id FROM communities WHERE deleted_at IS NULL AND visibility = 'PUBLIC')";

    /** The communities the viewer is an ACTIVE member of (private ones included: the viewer may read them), not deleted. */
    private static final String JOINED_SCOPE = "community_id IN (SELECT m.community_id FROM community_members m JOIN communities jc ON jc.id = m.community_id "
            + "WHERE m.user_id = :uid AND m.status = 'ACTIVE' AND jc.deleted_at IS NULL)";

    static String sql(FeedSort sort, boolean windowed, String scope) {
        return "SELECT p.id, p.title, p.body_preview, p.score, p.author_id, u.username AS author_name, p.community_id, p.created_at, cm.slug AS community_slug,\n"
                + "       (SELECT COUNT(*) FROM comments c WHERE c.post_id = p.id AND c.deleted_at IS NULL AND c.removed_at IS NULL) AS comment_count\n"
                + "FROM (\n"
                + "    SELECT id, title, LEFT(body, 200) AS body_preview, score, author_id, community_id, created_at, " + sort.key() + " AS sort_key\n"
                + "    FROM posts\n"
                + "    WHERE " + scope + " AND deleted_at IS NULL AND removed_at IS NULL" + (windowed ? " AND created_at > :since" : "") + "\n"
                + "    ORDER BY " + sort.key() + " DESC, id DESC\n"
                + "    LIMIT :limit OFFSET :offset\n"
                + ") p\n"
                + "JOIN users u ON u.id = p.author_id\n"
                + "JOIN communities cm ON cm.id = p.community_id\n"
                + "ORDER BY p.sort_key DESC, p.id DESC";
    }

    /**
     * The feed across all PUBLIC communities (public endpoint, the same for everybody, so the cache needs no viewer
     * check). Same sorts, windows and 365-day cap as a community feed; deleted and removed posts and posts of deleted or private
     * communities are never candidates. Only hot, page 0, size 20 is cached, under its own key.
     */
    public FeedResponse popular(int page, int size, FeedSort sort, FeedPeriod period) {
        if (sort != FeedSort.HOT || !FeedCache.isCacheable(page, size)) {
            return loadRows(null, null, page, size, sort, period);
        }
        FeedCache.Lookup lookup = cache.getPopular();
        if (lookup.status() == FeedCache.Lookup.Status.HIT) {
            cacheHits.increment();
            return lookup.value();
        }
        cacheMisses.increment();
        FeedResponse fresh = loadRows(null, null, page, size, sort, period);
        if (lookup.status() == FeedCache.Lookup.Status.MISS) {
            cache.putPopular(fresh);
        }
        return fresh;
    }

    /**
     * Home: hot (or another sort) posts from the communities the viewer has joined, never cached (it depends on the viewer). A viewer
     * with no joined community gets the public (popular) feed instead, and {@code personalised} says which one this is.
     */
    public HomeFeedResponse home(long viewerId, int page, int size, FeedSort sort, FeedPeriod period) {
        Integer joined = jdbc.sql("SELECT COUNT(*) FROM community_members m JOIN communities c ON c.id = m.community_id "
                        + "WHERE m.user_id = :uid AND m.status = 'ACTIVE' AND c.deleted_at IS NULL")
                .param("uid", viewerId).query(Integer.class).single();
        if (joined == 0) {
            return HomeFeedResponse.of(popular(page, size, sort, period), false);
        }
        return HomeFeedResponse.of(loadRows(null, viewerId, page, size, sort, period), true);
    }

    private FeedResponse load(Community community, int page, int size, FeedSort sort, FeedPeriod period) {
        return loadRows(community.getId(), null, page, size, sort, period);
    }

    /** One community when {@code communityId} is set, the viewer's joined communities when {@code viewerId} is set, else all public ones. */
    private FeedResponse loadRows(Long communityId, Long viewerId, int page, int size, FeedSort sort, FeedPeriod period) {
        // the connection's session zone is forced to UTC (application.yml), so a UTC LocalDateTime is exact
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);

        // one extra row tells us whether a next page exists, without a COUNT(*)
        Instant since = sort.windowStart(clock.instant(), period);
        boolean windowed = since != null;
        JdbcClient.StatementSpec statement = communityId != null ? jdbc.sql(sql(sort, windowed, false)).param("cid", communityId)
                : viewerId != null ? jdbc.sql(sql(sort, windowed, JOINED_SCOPE)).param("uid", viewerId)
                : jdbc.sql(sql(sort, windowed, true));
        List<FeedItem> rows = statement
                .param("now", now)
                .param("since", since == null ? now : LocalDateTime.ofInstant(since, ZoneOffset.UTC))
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
                rs.getLong("comment_count"), rs.getString("community_slug"));
    }
}
