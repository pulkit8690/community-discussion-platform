-- Comments, two levels deep: post -> comment -> reply.
-- post_id is stored on replies too, so a whole thread loads with one query on (post_id, parent_id, created_at).
--
-- What the database enforces:   a reply belongs to the SAME post as its parent
--                               (composite FK (parent_id, post_id) -> (id, post_id)).
-- What only the service enforces: the depth cap (a reply's parent must itself be top-level).
--                               MySQL cannot express that without a trigger.
-- A top-level comment has parent_id NULL, and a NULL column makes the composite FK skip the check.
CREATE TABLE comments (
    id         BIGINT      NOT NULL AUTO_INCREMENT,
    post_id    BIGINT      NOT NULL,
    parent_id  BIGINT      NULL,
    author_id  BIGINT      NOT NULL,
    body       TEXT        NOT NULL,
    score      INT         NOT NULL DEFAULT 0,
    created_at DATETIME(3) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_comments_id_post (id, post_id),
    KEY idx_comments_post_parent_created (post_id, parent_id, created_at),
    -- The composite FK below needs an index that STARTS with (parent_id, post_id) in that order;
    -- the index above has them reversed. Declared here so MySQL does not create an unnamed one.
    KEY idx_comments_parent_post (parent_id, post_id),
    KEY idx_comments_author (author_id),
    CONSTRAINT fk_comments_post   FOREIGN KEY (post_id)   REFERENCES posts (id),
    CONSTRAINT fk_comments_parent_same_post FOREIGN KEY (parent_id, post_id) REFERENCES comments (id, post_id),
    CONSTRAINT fk_comments_author FOREIGN KEY (author_id) REFERENCES users (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
