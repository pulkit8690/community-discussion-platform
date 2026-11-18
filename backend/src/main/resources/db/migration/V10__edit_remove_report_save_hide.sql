-- Edit, moderator removal, reports, saved items and hidden posts (Phase 4, checkpoint P4-2).

-- edited_at: set by an edit of the BODY (a title is immutable). removed_at / removed_by: a moderator (community owner or admin)
-- removed the item; removed_by is the moderator's user id, kept as an audit column without a foreign key. A removed item keeps its
-- row, its votes and its place in the thread, exactly like a deleted one, but it is shown as removed, not deleted.
ALTER TABLE posts
    ADD COLUMN edited_at  DATETIME(3) NULL,
    ADD COLUMN removed_at DATETIME(3) NULL,
    ADD COLUMN removed_by BIGINT      NULL;
ALTER TABLE comments
    ADD COLUMN edited_at  DATETIME(3) NULL,
    ADD COLUMN removed_at DATETIME(3) NULL,
    ADD COLUMN removed_by BIGINT      NULL;

-- One report per (reporter, target); repeating a report changes nothing. community_id is copied from the target so the
-- moderators of one community can list their reports with one indexed query.
CREATE TABLE reports (
    id          BIGINT                                   NOT NULL AUTO_INCREMENT,
    reporter_id BIGINT                                   NOT NULL,
    target_type ENUM ('POST', 'COMMENT')                 NOT NULL,
    target_id   BIGINT                                   NOT NULL,
    community_id BIGINT                                  NOT NULL,
    reason      ENUM ('SPAM', 'HARASSMENT', 'OFF_TOPIC', 'OTHER') NOT NULL,
    details     VARCHAR(500)                             NULL,
    status      ENUM ('OPEN', 'DISMISSED', 'ACTIONED')   NOT NULL DEFAULT 'OPEN',
    created_at  DATETIME(3)                              NOT NULL,
    resolved_by BIGINT                                   NULL,
    resolved_at DATETIME(3)                              NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_reports_reporter_target (reporter_id, target_type, target_id),
    KEY idx_reports_community_status (community_id, status, id),
    CONSTRAINT fk_reports_reporter FOREIGN KEY (reporter_id) REFERENCES users (id),
    CONSTRAINT fk_reports_community FOREIGN KEY (community_id) REFERENCES communities (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Per-user preferences. No foreign keys to posts or comments (saved_items points at either kind): a row whose target is
-- deleted, removed or no longer visible to the user is simply not returned.
CREATE TABLE saved_items (
    user_id     BIGINT                       NOT NULL,
    target_type ENUM ('POST', 'COMMENT')     NOT NULL,
    target_id   BIGINT                       NOT NULL,
    created_at  DATETIME(3)                  NOT NULL,
    PRIMARY KEY (user_id, target_type, target_id),
    KEY idx_saved_user_created (user_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE hidden_posts (
    user_id    BIGINT      NOT NULL,
    post_id    BIGINT      NOT NULL,
    created_at DATETIME(3) NOT NULL,
    PRIMARY KEY (user_id, post_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
