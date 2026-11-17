-- Community visibility, membership and roles (Phase 4, checkpoint P4-1).
--
-- visibility is set when a community is created and never changes (the application has no way to update it).
-- Every existing community, seeded or user-created, is PUBLIC.
ALTER TABLE communities
    ADD COLUMN visibility ENUM ('PUBLIC', 'PRIVATE') NOT NULL DEFAULT 'PUBLIC';

-- One row per (community, user). status PENDING is a join request to a private community; a rejected request or a left
-- membership deletes the row. The index on user_id answers "my communities" and the visibility check for one viewer.
CREATE TABLE community_members (
    community_id BIGINT                          NOT NULL,
    user_id      BIGINT                          NOT NULL,
    role         ENUM ('OWNER', 'ADMIN', 'MEMBER') NOT NULL,
    status       ENUM ('ACTIVE', 'PENDING')        NOT NULL,
    created_at   DATETIME(3)                     NOT NULL,
    PRIMARY KEY (community_id, user_id),
    KEY idx_members_user (user_id),
    CONSTRAINT fk_members_community FOREIGN KEY (community_id) REFERENCES communities (id),
    CONSTRAINT fk_members_user FOREIGN KEY (user_id) REFERENCES users (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Existing owners become OWNER / ACTIVE members. The seeded communities have no owner and so no members.
INSERT INTO community_members (community_id, user_id, role, status, created_at)
SELECT id, owner_id, 'OWNER', 'ACTIVE', created_at
FROM communities
WHERE owner_id IS NOT NULL;
