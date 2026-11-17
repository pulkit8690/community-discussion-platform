package com.community.discussion.indexing;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/** Deletes outbox rows that were published more than 7 days ago, once a day, in small chunks. Unpublished rows are never touched. */
@Component
@ConditionalOnIndexingPublisher
public class OutboxCleanup {

    static final Duration RETENTION = Duration.ofDays(7);
    private static final int CHUNK = 1_000;
    private static final Logger log = LoggerFactory.getLogger(OutboxCleanup.class);

    private final JdbcClient jdbc;
    private final Clock clock;

    public OutboxCleanup(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Scheduled(cron = "${search.indexing.cleanup-cron:0 30 3 * * *}", zone = "UTC")
    public void scheduled() {
        try {
            int deleted = cleanup();
            if (deleted > 0) {
                log.info("Outbox cleanup removed {} published rows older than {} days", deleted, RETENTION.toDays());
            }
        } catch (RuntimeException e) {
            log.warn("Outbox cleanup failed, will retry tomorrow: {}", e.toString());
        }
    }

    /** Returns how many rows were deleted. The cutoff is taken from the app's UTC clock, like every other timestamp. */
    public int cleanup() {
        LocalDateTime cutoff = LocalDateTime.ofInstant(clock.instant().minus(RETENTION), ZoneOffset.UTC);
        int total = 0;
        int deleted;
        do {
            deleted = jdbc.sql("DELETE FROM outbox WHERE published = true AND created_at < :cutoff LIMIT " + CHUNK)
                    .param("cutoff", cutoff).update();
            total += deleted;
        } while (deleted == CHUNK);
        return total;
    }
}
