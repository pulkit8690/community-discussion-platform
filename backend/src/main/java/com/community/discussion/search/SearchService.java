package com.community.discussion.search;

import com.community.discussion.post.PostVisibility;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Semantic search with a keyword fallback (not hybrid: the two never mix in one response).
 *
 * <p>Vector path: nearest K x 3 points from Qdrant, hydrated from MySQL through the one visibility predicate (a deleted
 * post, or a post in a deleted community, can still be in Qdrant; it is never returned), in similarity order, then the
 * relative cut, then K. Anything else (embedder error or timeout, an open breaker, Qdrant down or missing its collection,
 * no usable hit, indexing switched off) serves the MySQL FULLTEXT query instead and says so in {@code servedBy}.
 */
@Service
public class SearchService {

    private static final Logger log = LoggerFactory.getLogger(SearchService.class);

    static final String VECTOR = "vector";
    static final String FULLTEXT = "fulltext";

    private static final String SELECT = """
            SELECT p.id, p.title, LEFT(p.body, 200) AS body_preview, p.score, c.slug AS community_slug,
                   u.username AS author_name, p.created_at,
                   (SELECT COUNT(*) FROM comments cm WHERE cm.post_id = p.id AND cm.deleted_at IS NULL AND cm.removed_at IS NULL) AS comment_count""";
    private static final String FROM = """
            FROM posts p JOIN communities c ON c.id = p.community_id JOIN users u ON u.id = p.author_id""";

    private final JdbcClient jdbc;
    private final SearchProperties properties;
    private final ObjectProvider<VectorSearcher> vectorSearcher;
    private final MeterRegistry meters;

    public SearchService(JdbcClient jdbc, SearchProperties properties, ObjectProvider<VectorSearcher> vectorSearcher,
                         MeterRegistry meters) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.vectorSearcher = vectorSearcher;
        this.meters = meters;
    }

    public SearchResponse search(String query, Long viewerId) {
        long started = System.nanoTime();
        List<SearchResult> results = null;
        String servedBy = FULLTEXT;
        VectorSearcher vector = vectorSearcher.getIfAvailable();
        if (vector != null) {
            try {
                List<SearchResult> fromVector = vectorResults(vector, query, viewerId);
                if (!fromVector.isEmpty()) {
                    results = fromVector;
                    servedBy = VECTOR;
                }
            } catch (CallNotPermittedException e) {
                log.info("search: embedding breaker is open, serving the keyword fallback");
            } catch (RuntimeException e) {
                log.warn("search: vector path failed ({}), serving the keyword fallback", e.toString());
            }
        }
        if (results == null) {
            results = fulltext(query, viewerId);
        }
        meters.counter("search_served", "path", servedBy).increment();
        log.info("search served by {} with {} result(s) in {} ms", servedBy, results.size(), (System.nanoTime() - started) / 1_000_000);
        return new SearchResponse(results, servedBy);
    }

    /**
     * The semantic hits only, as an anonymous reader sees them (public communities, nothing deleted or removed): the same
     * Qdrant query, hydration through the one visibility predicate and relative cut as {@link #search}, but never the
     * keyword fallback. Used by AI Answer, whose output is shared between users, so it must not depend on who is asking.
     *
     * @return empty when the vector path is not configured at all (indexing switched off)
     * @throws RuntimeException the embedder, its breaker or Qdrant failed (the caller decides what that means)
     */
    public Optional<List<SearchResult>> publicSemanticHits(String query) {
        VectorSearcher vector = vectorSearcher.getIfAvailable();
        if (vector == null) {
            return Optional.empty();
        }
        return Optional.of(vectorResults(vector, query, null));
    }

    private List<SearchResult> vectorResults(VectorSearcher vector, String query, Long viewerId) {
        List<VectorHit> hits = vector.search(query, properties.limit() * properties.overFetch());
        if (hits.isEmpty()) {
            return List.of();
        }
        Map<Long, SearchResult> rows = hydrate(hits.stream().map(VectorHit::postId).distinct().toList(), viewerId);
        List<SearchResult> ordered = new ArrayList<>();
        for (VectorHit hit : hits) {
            SearchResult row = rows.get(hit.postId());
            if (row != null) {
                ordered.add(row.withSimilarity(hit.similarity()));
            }
        }
        return relativeCut(ordered, properties.relativeCut(), properties.limit());
    }

    /**
     * Keeps results (best first) whose similarity is at least {@code cut} x the best usable one, at most {@code limit}.
     * The best one always survives. A best score that is zero or negative has no meaningful ratio, so only it is kept.
     */
    static List<SearchResult> relativeCut(List<SearchResult> bestFirst, double cut, int limit) {
        if (bestFirst.isEmpty()) {
            return bestFirst;
        }
        double top = bestFirst.getFirst().similarity();
        List<SearchResult> kept = new ArrayList<>();
        for (SearchResult result : bestFirst) {
            if (kept.size() >= limit) {
                break;
            }
            if (kept.isEmpty() || (top > 0 && result.similarity() >= top * cut)) {
                kept.add(result);
            }
        }
        return kept;
    }

    private Map<Long, SearchResult> hydrate(List<Long> ids, Long viewerId) {
        return jdbc.sql(SELECT + "\n" + FROM + "\nWHERE p.id IN (:ids) AND " + PostVisibility.where())
                .param("ids", ids).param("viewer", PostVisibility.viewerParam(viewerId))
                .query((rs, n) -> map(rs, 0))
                .list().stream().collect(Collectors.toMap(SearchResult::id, Function.identity()));
    }

    private List<SearchResult> fulltext(String query, Long viewerId) {
        return jdbc.sql(SELECT + ", MATCH(p.title, p.body) AGAINST (:q IN NATURAL LANGUAGE MODE) AS relevance\n" + FROM
                        + "\nWHERE MATCH(p.title, p.body) AGAINST (:q IN NATURAL LANGUAGE MODE) AND " + PostVisibility.where()
                        + "\nORDER BY relevance DESC, p.id DESC LIMIT :limit")
                .param("q", query).param("viewer", PostVisibility.viewerParam(viewerId))
                .param("limit", properties.limit())
                .query((rs, n) -> map(rs, rs.getDouble("relevance")))
                .list();
    }

    private static SearchResult map(ResultSet rs, double similarity) throws SQLException {
        Instant createdAt = rs.getObject("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC);
        return new SearchResult(rs.getLong("id"), rs.getString("title"), rs.getString("body_preview"), rs.getInt("score"),
                rs.getString("community_slug"), rs.getString("author_name"), createdAt, rs.getLong("comment_count"), similarity);
    }
}
