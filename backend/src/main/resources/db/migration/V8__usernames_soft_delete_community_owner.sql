-- Usernames, soft deletes, and community owners (checkpoint 10a).
--
-- users.username: existing rows are backfilled as 'user<id>' BEFORE the NOT NULL and UNIQUE constraints are added,
-- so the migration works on a database that already has users. The column uses the table's utf8mb4_0900_ai_ci
-- collation, so "Bob" and "bob" collide. Format rules (3-20 of letters, digits, underscore, hyphen) are enforced by
-- the application, not here.
ALTER TABLE users ADD COLUMN username VARCHAR(20) NULL AFTER email;
UPDATE users SET username = CONCAT('user', id);
ALTER TABLE users
    MODIFY COLUMN username VARCHAR(20) NOT NULL,
    ADD UNIQUE KEY uq_users_username (username);

-- Soft delete: the row stays (threads, replies, votes and the outbox keep pointing at it); deleted_at says when.
-- A deleted post or comment has its body blanked by the application in the same statement.
ALTER TABLE posts ADD COLUMN deleted_at DATETIME(3) NULL;
ALTER TABLE comments ADD COLUMN deleted_at DATETIME(3) NULL;

-- Communities: an owner (NULL for the seeded ones, which can never be deleted through the API) and a soft delete.
-- A deleted community keeps its row, so its slug stays reserved forever (the unique key still covers it).
-- The index is declared explicitly so MySQL does not create an unnamed one for the foreign key.
ALTER TABLE communities
    ADD COLUMN owner_id BIGINT NULL,
    ADD COLUMN deleted_at DATETIME(3) NULL,
    ADD KEY idx_communities_owner (owner_id),
    ADD CONSTRAINT fk_communities_owner FOREIGN KEY (owner_id) REFERENCES users (id);
