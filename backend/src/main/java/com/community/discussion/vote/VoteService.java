package com.community.discussion.vote;

import com.community.discussion.common.ConflictException;
import com.community.discussion.community.CommunityMembers;
import com.community.discussion.common.ResourceNotFoundException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * One transaction per vote, one lock order for everyone: the TARGET row first, then the vote row.
 *
 * <p><b>Why the target lock first.</b> Every voter on one post (or comment) queues on that row, so for a given
 * target there is exactly one vote transaction at a time: the same user's parallel requests and different users'
 * requests are all serialized. That is what makes "read my old vote, compute the delta, write" safe.
 *
 * <p><b>Why READ_COMMITTED (option a), not a plain read under REPEATABLE READ (option b).</b>
 * Under REPEATABLE READ a {@code SELECT ... FOR UPDATE} on a vote row that does not exist yet takes a GAP lock.
 * Gap locks from two transactions voting on DIFFERENT targets (so not serialized by the target lock) can
 * overlap on the same index gap, and then each one's INSERT waits for the other's gap lock: a deadlock.
 * Under READ_COMMITTED InnoDB takes no gap locks for this read, so that cycle cannot form, and every statement
 * reads the latest committed data, so there is no stale snapshot to reason about. Option (b) would also be
 * correct, but only while no consistent read happens before the target lock (the snapshot starts at the first
 * plain SELECT); that is an invisible rule one future edit can break. READ_COMMITTED does not depend on
 * statement order. (MySQL 8 defaults to ROW binary logging, which READ_COMMITTED requires.)
 *
 * <p>No retry loop: if a deadlock ever happens it should surface as a failure, not be hidden.
 */
@Service
public class VoteService {

    private static final String POST_LOCK_SQL = """
            SELECT (p.deleted_at IS NOT NULL OR p.removed_at IS NOT NULL) AS item_deleted, c.deleted_at IS NOT NULL AS community_deleted,
                   c.id AS community_id, c.visibility
            FROM posts p JOIN communities c ON c.id = p.community_id
            WHERE p.id = :id FOR UPDATE OF p""";

    private static final String COMMENT_LOCK_SQL = """
            SELECT (cm.deleted_at IS NOT NULL OR cm.removed_at IS NOT NULL) AS item_deleted, c.deleted_at IS NOT NULL AS community_deleted,
                   (p.deleted_at IS NOT NULL OR p.removed_at IS NOT NULL) AS post_deleted, c.id AS community_id, c.visibility
            FROM comments cm JOIN posts p ON p.id = cm.post_id JOIN communities c ON c.id = p.community_id
            WHERE cm.id = :id FOR UPDATE OF cm""";

    private final JdbcClient jdbc;
    private final CommunityMembers members;

    public VoteService(JdbcClient jdbc, CommunityMembers members) {
        this.jdbc = jdbc;
        this.members = members;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public VoteResponse vote(TargetType type, long targetId, long userId, int value) {
        String table = type.table();

        // 1. lock the target row (also the existence check: no row, no vote). The community row is only READ (FOR UPDATE
        // OF names the one table to lock), so voters of different posts never queue on their community.
        String notFound = type == TargetType.POST ? "Post not found." : "Comment not found.";
        long[] communityId = new long[1];
        boolean[] privateCommunity = new boolean[1];
        boolean[] flags = jdbc.sql(type == TargetType.POST ? POST_LOCK_SQL : COMMENT_LOCK_SQL)
                .param("id", targetId)
                .query((rs, n) -> {
                    communityId[0] = rs.getLong("community_id");
                    privateCommunity[0] = "PRIVATE".equals(rs.getString("visibility"));
                    return new boolean[]{rs.getBoolean("community_deleted"), rs.getBoolean("item_deleted"),
                            type == TargetType.COMMENT && rs.getBoolean("post_deleted")};
                })
                .optional()
                .orElseThrow(() -> new ResourceNotFoundException(notFound));
        if (privateCommunity[0] && !members.isActive(communityId[0], userId)) {
            throw new ResourceNotFoundException(notFound); // a private post is invisible to non-members: voting on it is a 404
        }
        if (flags[0]) {
            throw new ResourceNotFoundException(notFound); // its community was deleted
        }
        if (flags[2]) {
            // a live comment under a deleted post is closed too: the thread is read-only, so voting on it is a 409 like commenting
            throw new ConflictException("Post deleted", "Comments on a deleted or removed post cannot be voted on.");
        }
        if (flags[1]) {
            throw new ConflictException(type == TargetType.POST ? "Post deleted" : "Comment deleted",
                    "A deleted or removed " + (type == TargetType.POST ? "post" : "comment") + " cannot be voted on.");
        }

        // 2. my existing vote, if any (locking read; no gap lock under READ_COMMITTED)
        Integer existing = jdbc.sql("""
                        SELECT value FROM votes
                        WHERE user_id = :user AND target_type = :type AND target_id = :target FOR UPDATE""")
                .param("user", userId).param("type", type.name()).param("target", targetId)
                .query(Integer.class).optional().orElse(null);

        // 3. the state machine
        VoteTransition transition = VoteTransition.of(existing, value);
        switch (transition.action()) {
            case INSERT -> jdbc.sql("INSERT INTO votes (user_id, target_type, target_id, value) VALUES (:user, :type, :target, :value)")
                    .param("user", userId).param("type", type.name()).param("target", targetId).param("value", value)
                    .update();
            case UPDATE -> jdbc.sql("UPDATE votes SET value = :value WHERE user_id = :user AND target_type = :type AND target_id = :target")
                    .param("user", userId).param("type", type.name()).param("target", targetId).param("value", value)
                    .update();
            case DELETE -> jdbc.sql("DELETE FROM votes WHERE user_id = :user AND target_type = :type AND target_id = :target")
                    .param("user", userId).param("type", type.name()).param("target", targetId)
                    .update();
            case NONE -> { }
        }

        // 4. atomic deltas in SQL, never a score computed in Java. score, upvotes and downvotes change in the SAME statement, so
        // score = upvotes - downvotes holds at every commit (the up and down counts are what controversial and best sorting need)
        if (transition.delta() != 0) {
            int oldValue = existing == null ? 0 : existing;
            int upDelta = (value == 1 ? 1 : 0) - (oldValue == 1 ? 1 : 0);
            int downDelta = (value == -1 ? 1 : 0) - (oldValue == -1 ? 1 : 0);
            jdbc.sql("UPDATE " + table + " SET score = score + :delta, upvotes = upvotes + :up, downvotes = downvotes + :down WHERE id = :id")
                    .param("delta", transition.delta()).param("up", upDelta).param("down", downDelta).param("id", targetId).update();
        }

        int score = jdbc.sql("SELECT score FROM " + table + " WHERE id = :id")
                .param("id", targetId).query(Integer.class).single();
        return new VoteResponse(score, value);
    }
}
