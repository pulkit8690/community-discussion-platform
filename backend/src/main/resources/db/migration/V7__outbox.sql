-- Transactional outbox. A row is written in the same transaction as the post it describes.
-- The Week 3 publisher claims unpublished rows with
--   SELECT ... WHERE published = 0 ORDER BY id LIMIT 100 FOR UPDATE SKIP LOCKED
-- which is what idx_outbox_published_id serves, and marks only broker-acked rows published.
CREATE TABLE outbox (
    id           BIGINT      NOT NULL AUTO_INCREMENT,
    aggregate_id BIGINT      NOT NULL,
    event_type   VARCHAR(50) NOT NULL,
    payload      JSON        NOT NULL,
    created_at   DATETIME(3) NOT NULL,
    published    TINYINT(1)  NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_outbox_published_id (published, id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
