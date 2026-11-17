-- One row per (user, target). "No row" means no vote; a stored value is only 1 or -1, never 0.
-- The composite primary key is the one-vote-per-user rule, and the lookup index for the vote
-- transaction's locking read (SELECT ... FOR UPDATE on this key).
-- target_id points at posts or comments depending on target_type, so it cannot be a foreign key.
CREATE TABLE votes (
    user_id     BIGINT                  NOT NULL,
    target_type ENUM ('POST', 'COMMENT') NOT NULL,
    target_id   BIGINT                  NOT NULL,
    value       TINYINT                 NOT NULL,
    PRIMARY KEY (user_id, target_type, target_id),
    CONSTRAINT ck_votes_value CHECK (value IN (1, -1)),
    CONSTRAINT fk_votes_user FOREIGN KEY (user_id) REFERENCES users (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
