CREATE TABLE smoke_votes (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    target_id BIGINT NOT NULL,
    value TINYINT NOT NULL,
    UNIQUE KEY uq_vote (user_id, target_id)
);
