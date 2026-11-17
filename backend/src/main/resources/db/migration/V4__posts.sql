-- Posts. score is the raw vote total and changes only through
--   UPDATE posts SET score = score + :delta
-- There is deliberately no stored "hot" column: the hot value is computed in ORDER BY (plan section 3).
--
-- idx_posts_community_created serves the feed's 7-day window: community_id equality, created_at range.
-- ft_posts_title_body backs the FULLTEXT fallback. InnoDB FULLTEXT ignores words shorter than
-- innodb_ft_min_token_size (3 by default) and a built-in stopword list.
CREATE TABLE posts (
    id           BIGINT       NOT NULL AUTO_INCREMENT,
    community_id BIGINT       NOT NULL,
    author_id    BIGINT       NOT NULL,
    title        VARCHAR(300) NOT NULL,
    body         TEXT         NOT NULL,
    score        INT          NOT NULL DEFAULT 0,
    created_at   DATETIME(3)  NOT NULL,
    PRIMARY KEY (id),
    KEY idx_posts_community_created (community_id, created_at),
    KEY idx_posts_author (author_id),
    FULLTEXT KEY ft_posts_title_body (title, body),
    CONSTRAINT fk_posts_community FOREIGN KEY (community_id) REFERENCES communities (id),
    CONSTRAINT fk_posts_author    FOREIGN KEY (author_id)    REFERENCES users (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
