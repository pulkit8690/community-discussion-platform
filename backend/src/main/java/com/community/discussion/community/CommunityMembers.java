package com.community.discussion.community;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** The community_members table: plain SQL, one place. Nothing here decides who may do what; that is CommunityAccess and MembershipService. */
@Component
public class CommunityMembers {

    /** A member as listed to a leader. */
    public record MemberRow(long userId, String username, MemberRole role, MemberStatus status, Instant since) {
    }

    private final JdbcClient jdbc;

    public CommunityMembers(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Membership> find(long communityId, long userId) {
        return jdbc.sql("SELECT role, status FROM community_members WHERE community_id = :c AND user_id = :u")
                .param("c", communityId).param("u", userId)
                .query((rs, n) -> new Membership(MemberRole.valueOf(rs.getString("role")), MemberStatus.valueOf(rs.getString("status"))))
                .optional();
    }

    public boolean isActive(long communityId, long userId) {
        return find(communityId, userId).map(Membership::isActive).orElse(false);
    }

    /**
     * Inserts the row if there is none and returns what is there afterwards. Race-safe without a pre-check: the primary
     * key decides, and a second concurrent request for the same (community, user) changes nothing (8 parallel requests end
     * as one row). An existing row is never changed here, so joining twice, or joining while pending, is a no-op.
     */
    public Membership join(long communityId, long userId, MemberRole role, MemberStatus status, Instant now) {
        jdbc.sql("""
                        INSERT INTO community_members (community_id, user_id, role, status, created_at)
                        VALUES (:c, :u, :role, :status, :now)
                        ON DUPLICATE KEY UPDATE community_id = community_id""")
                .param("c", communityId).param("u", userId).param("role", role.name()).param("status", status.name())
                .param("now", LocalDateTime.ofInstant(now, ZoneOffset.UTC)).update();
        return find(communityId, userId).orElseThrow();
    }

    public int delete(long communityId, long userId) {
        return jdbc.sql("DELETE FROM community_members WHERE community_id = :c AND user_id = :u")
                .param("c", communityId).param("u", userId).update();
    }

    /** PENDING to ACTIVE; true only if a pending row was there (so two approvals, or approve after reject, cannot both succeed). */
    public boolean approve(long communityId, long userId) {
        return jdbc.sql("UPDATE community_members SET status = 'ACTIVE' WHERE community_id = :c AND user_id = :u AND status = 'PENDING'")
                .param("c", communityId).param("u", userId).update() == 1;
    }

    /** A rejected request is deleted; true only if a pending row was there. */
    public boolean reject(long communityId, long userId) {
        return jdbc.sql("DELETE FROM community_members WHERE community_id = :c AND user_id = :u AND status = 'PENDING'")
                .param("c", communityId).param("u", userId).update() == 1;
    }

    /** Changes the role of an ACTIVE, non-owner member; true if a row changed. */
    public boolean changeRole(long communityId, long userId, MemberRole role) {
        return jdbc.sql("UPDATE community_members SET role = :role WHERE community_id = :c AND user_id = :u AND status = 'ACTIVE' AND role <> 'OWNER'")
                .param("c", communityId).param("u", userId).param("role", role.name()).update() == 1;
    }

    public List<MemberRow> list(long communityId, MemberStatus status) {
        return jdbc.sql("""
                        SELECT m.user_id, u.username, m.role, m.status, m.created_at
                        FROM community_members m JOIN users u ON u.id = m.user_id
                        WHERE m.community_id = :c AND m.status = :status
                        ORDER BY FIELD(m.role, 'OWNER', 'ADMIN', 'MEMBER'), m.created_at, m.user_id
                        LIMIT 500""")
                .param("c", communityId).param("status", status.name())
                .query((rs, n) -> new MemberRow(rs.getLong("user_id"), rs.getString("username"),
                        MemberRole.valueOf(rs.getString("role")), MemberStatus.valueOf(rs.getString("status")),
                        rs.getObject("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC)))
                .list();
    }

    /** The viewer's own rows for several communities in one query. */
    public Map<Long, Membership> forUser(long userId, Collection<Long> communityIds) {
        Map<Long, Membership> result = new HashMap<>();
        if (communityIds.isEmpty()) {
            return result;
        }
        jdbc.sql("SELECT community_id, role, status FROM community_members WHERE user_id = :u AND community_id IN (:ids)")
                .param("u", userId).param("ids", communityIds)
                .query((rs, n) -> {
                    result.put(rs.getLong("community_id"),
                            new Membership(MemberRole.valueOf(rs.getString("role")), MemberStatus.valueOf(rs.getString("status"))));
                    return null;
                }).list();
        return result;
    }

    /** ACTIVE members per community, computed on read (a COUNT over the primary key range, no stored counter to drift). */
    public Map<Long, Integer> activeCounts(Collection<Long> communityIds) {
        Map<Long, Integer> result = new HashMap<>();
        if (communityIds.isEmpty()) {
            return result;
        }
        jdbc.sql("SELECT community_id, COUNT(*) AS n FROM community_members WHERE status = 'ACTIVE' AND community_id IN (:ids) GROUP BY community_id")
                .param("ids", communityIds)
                .query((rs, n) -> {
                    result.put(rs.getLong("community_id"), rs.getInt("n"));
                    return null;
                }).list();
        return result;
    }

    /** Usernames of the OWNER and ADMINs of each community, the owner first. */
    public Map<Long, List<String>> leaderNames(Collection<Long> communityIds) {
        Map<Long, List<String>> result = new LinkedHashMap<>();
        if (communityIds.isEmpty()) {
            return result;
        }
        jdbc.sql("""
                        SELECT m.community_id, u.username
                        FROM community_members m JOIN users u ON u.id = m.user_id
                        WHERE m.status = 'ACTIVE' AND m.role IN ('OWNER', 'ADMIN') AND m.community_id IN (:ids)
                        ORDER BY m.community_id, FIELD(m.role, 'OWNER', 'ADMIN'), m.created_at, m.user_id""")
                .param("ids", communityIds)
                .query((rs, n) -> {
                    result.computeIfAbsent(rs.getLong("community_id"), k -> new ArrayList<>()).add(rs.getString("username"));
                    return null;
                }).list();
        return result;
    }
}
