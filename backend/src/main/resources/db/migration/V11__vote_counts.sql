-- Up and down vote counts next to the score (Phase 4, checkpoint P4-3).
--
-- Invariant: score = upvotes - downvotes = SUM(votes.value) for every post and comment. The vote transaction changes all three
-- in ONE atomic UPDATE. The counts are what "controversial" (posts) and "best" (comments, a Wilson lower bound) need; the score alone cannot
-- tell 50 up and 50 down from 0 and 0.
ALTER TABLE posts
    ADD COLUMN upvotes   INT NOT NULL DEFAULT 0,
    ADD COLUMN downvotes INT NOT NULL DEFAULT 0;
ALTER TABLE comments
    ADD COLUMN upvotes   INT NOT NULL DEFAULT 0,
    ADD COLUMN downvotes INT NOT NULL DEFAULT 0;

-- Backfill from the votes table (the source of truth). A no-op on an empty database.
UPDATE posts p
SET p.upvotes   = (SELECT COUNT(*) FROM votes v WHERE v.target_type = 'POST' AND v.target_id = p.id AND v.value = 1),
    p.downvotes = (SELECT COUNT(*) FROM votes v WHERE v.target_type = 'POST' AND v.target_id = p.id AND v.value = -1);
UPDATE comments c
SET c.upvotes   = (SELECT COUNT(*) FROM votes v WHERE v.target_type = 'COMMENT' AND v.target_id = c.id AND v.value = 1),
    c.downvotes = (SELECT COUNT(*) FROM votes v WHERE v.target_type = 'COMMENT' AND v.target_id = c.id AND v.value = -1);
