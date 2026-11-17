-- Users. email is unique under a case-insensitive collation, so "A@x.com" and "a@x.com" collide.
-- created_at has no DEFAULT on purpose: the app always supplies it from its UTC Clock, and a missing
-- value should fail loudly instead of silently using the server's time zone.
CREATE TABLE users (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    email         VARCHAR(255) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    created_at    DATETIME(3)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_users_email (email)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
