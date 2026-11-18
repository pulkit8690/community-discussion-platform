package com.community.discussion.admin;

import com.community.discussion.indexing.ConditionalOnIndexingConsumer;
import com.community.discussion.indexing.PostIndexer;
import com.community.discussion.indexing.QdrantIndex;
import com.community.discussion.outbox.PostCreatedPayload;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * Rebuilds the vector index from MySQL, the repair path (a new embedding profile, a wiped or lost collection, missed
 * events). Posts are read by id in batches of 100 (keyset paging, so a concurrent insert never shifts a page) and go
 * through the same {@link PostIndexer} as live events: same breaker, same 2 s embedding limit, same deterministic point
 * id, so running it twice changes nothing. Deleted posts and posts in deleted communities are not indexed, and their
 * points are removed if one is still there. It stops at the first failure and reports how far it got.
 */
@Service
@ConditionalOnIndexingConsumer
public class ReindexService {

    private static final Logger log = LoggerFactory.getLogger(ReindexService.class);
    static final int BATCH_SIZE = 100;

    public record Result(int indexed, int removed, int batches) {
    }

    /** The reindex stopped part-way; {@code done} is what had been finished. */
    public static class ReindexInterruptedException extends RuntimeException {
        private final Result done;

        ReindexInterruptedException(Result done, Throwable cause) {
            super("Reindex stopped after " + done.indexed() + " indexed and " + done.removed()
                    + " removed: the embedding model or Qdrant is unavailable. Run it again once they are back.", cause);
            this.done = done;
        }

        public Result done() {
            return done;
        }
    }

    private static final String BATCH_SQL = """
            SELECT p.id, p.community_id, p.title, p.body, p.created_at,
                   (p.deleted_at IS NOT NULL OR p.removed_at IS NOT NULL OR c.deleted_at IS NOT NULL) AS gone
            FROM posts p JOIN communities c ON c.id = p.community_id
            WHERE p.id > :last ORDER BY p.id LIMIT :limit""";

    private final JdbcClient jdbc;
    private final PostIndexer indexer;
    private final QdrantIndex qdrant;

    public ReindexService(JdbcClient jdbc, PostIndexer indexer, QdrantIndex qdrant) {
        this.jdbc = jdbc;
        this.indexer = indexer;
        this.qdrant = qdrant;
    }

    public Result reindex() {
        qdrant.resetCollectionState(); // the collection may have been wiped behind our back: check and recreate it
        int indexed = 0;
        int removed = 0;
        int batches = 0;
        long last = 0;
        try {
            while (true) {
                List<Row> rows = jdbc.sql(BATCH_SQL).param("last", last).param("limit", BATCH_SIZE)
                        .query((rs, n) -> new Row(rs.getLong("id"), rs.getLong("community_id"), rs.getString("title"),
                                rs.getString("body"), rs.getObject("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                                rs.getBoolean("gone")))
                        .list();
                if (rows.isEmpty()) {
                    break;
                }
                for (Row row : rows) {
                    if (row.gone()) {
                        indexer.forget(row.id());
                        removed++;
                    } else {
                        indexer.index(new PostCreatedPayload(row.id(), row.communityId(), row.title(), row.body(), row.createdAt()));
                        indexed++;
                    }
                    last = row.id();
                }
                batches++;
            }
        } catch (RuntimeException e) {
            throw new ReindexInterruptedException(new Result(indexed, removed, batches), e);
        }
        log.info("reindex finished: {} indexed, {} removed, {} batches", indexed, removed, batches);
        return new Result(indexed, removed, batches);
    }

    private record Row(long id, long communityId, String title, String body, Instant createdAt, boolean gone) {
    }
}
