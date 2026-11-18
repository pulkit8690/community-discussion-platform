package com.community.discussion.report;

import com.community.discussion.common.BadInputException;
import com.community.discussion.common.ConflictException;
import com.community.discussion.common.ForbiddenException;
import com.community.discussion.common.ResourceNotFoundException;
import com.community.discussion.community.Community;
import com.community.discussion.community.CommunityMembers;
import com.community.discussion.community.CommunityRepository;
import com.community.discussion.community.Membership;
import com.community.discussion.moderation.ModerationService;
import com.community.discussion.post.PostVisibility;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * Reports of posts and comments. Anyone who can READ an item may report it (a private post is a 404 to everyone else), once
 * per item (repeating is idempotent); reporting your own content is a 400, and a deleted or removed item a 409. The owner
 * and admins of the community list the reports and resolve them: DISMISS, or REMOVE (which removes the item through the
 * same ModerationService, in the same transaction, so a post removal writes its outbox row).
 */
@Service
public class ReportService {

    public enum TargetKind {
        POST, COMMENT
    }

    public enum Reason {
        SPAM, HARASSMENT, OFF_TOPIC, OTHER
    }

    public enum Status {
        OPEN, DISMISSED, ACTIONED
    }

    public enum Action {
        DISMISS, REMOVE
    }

    /** What a moderator sees. The reporter is a username (never an email); {@code excerpt} is the post title or the start of the comment, null once the item is gone. */
    public record ReportView(long id, TargetKind targetType, long targetId, Long postId, Reason reason, String details,
                             Status status, String reporter, Instant createdAt, String excerpt) {
    }

    public record ReportPage(List<ReportView> items, int page, int size, boolean hasNext) {
    }

    private record Target(long communityId, long authorId, boolean gone, boolean communityDeleted, boolean readable) {
    }

    private static final String POST_TARGET = """
            SELECT p.community_id, p.author_id, (p.deleted_at IS NOT NULL OR p.removed_at IS NOT NULL) AS gone,
                   c.deleted_at IS NOT NULL AS community_deleted,
                   (c.visibility = 'PUBLIC' OR EXISTS (SELECT 1 FROM community_members vm WHERE vm.community_id = c.id
                        AND vm.user_id = :viewer AND vm.status = 'ACTIVE')) AS readable
            FROM posts p JOIN communities c ON c.id = p.community_id WHERE p.id = :id""";

    private static final String COMMENT_TARGET = """
            SELECT p.community_id, cm.author_id,
                   (cm.deleted_at IS NOT NULL OR cm.removed_at IS NOT NULL OR p.deleted_at IS NOT NULL OR p.removed_at IS NOT NULL) AS gone,
                   c.deleted_at IS NOT NULL AS community_deleted,
                   (c.visibility = 'PUBLIC' OR EXISTS (SELECT 1 FROM community_members vm WHERE vm.community_id = c.id
                        AND vm.user_id = :viewer AND vm.status = 'ACTIVE')) AS readable
            FROM comments cm JOIN posts p ON p.id = cm.post_id JOIN communities c ON c.id = p.community_id WHERE cm.id = :id""";

    private static final String VIEW_SELECT = """
            SELECT r.id, r.target_type, r.target_id, COALESCE(p.id, cm.post_id) AS post_id, r.reason, r.details, r.status,
                   u.username AS reporter, r.created_at,
                   CASE WHEN r.target_type = 'POST' AND p.deleted_at IS NULL AND p.removed_at IS NULL THEN p.title
                        WHEN r.target_type = 'COMMENT' AND cm.deleted_at IS NULL AND cm.removed_at IS NULL THEN LEFT(cm.body, 200)
                   END AS excerpt
            FROM reports r
            JOIN users u ON u.id = r.reporter_id
            LEFT JOIN posts p ON r.target_type = 'POST' AND p.id = r.target_id
            LEFT JOIN comments cm ON r.target_type = 'COMMENT' AND cm.id = r.target_id""";

    private final JdbcClient jdbc;
    private final CommunityRepository communities;
    private final CommunityMembers members;
    private final ModerationService moderation;
    private final Clock clock;

    public ReportService(JdbcClient jdbc, CommunityRepository communities, CommunityMembers members,
                         ModerationService moderation, Clock clock) {
        this.jdbc = jdbc;
        this.communities = communities;
        this.members = members;
        this.moderation = moderation;
        this.clock = clock;
    }

    /** Idempotent: a second report of the same item by the same user returns the first one. */
    @Transactional
    public ReportView report(TargetKind kind, long targetId, long reporterId, Reason reason, String details) {
        Target target = jdbc.sql(kind == TargetKind.POST ? POST_TARGET : COMMENT_TARGET)
                .param("id", targetId).param("viewer", PostVisibility.viewerParam(reporterId))
                .query((rs, n) -> new Target(rs.getLong("community_id"), rs.getLong("author_id"), rs.getBoolean("gone"),
                        rs.getBoolean("community_deleted"), rs.getBoolean("readable")))
                .optional()
                .orElseThrow(() -> new ResourceNotFoundException(kind == TargetKind.POST ? "Post not found." : "Comment not found."));
        if (target.communityDeleted() || !target.readable()) {
            throw new ResourceNotFoundException(kind == TargetKind.POST ? "Post not found." : "Comment not found.");
        }
        if (target.authorId() == reporterId) {
            throw new BadInputException("target", "you cannot report your own content");
        }
        if (target.gone()) {
            throw new ConflictException("Already gone", "This content has been deleted or removed.");
        }
        jdbc.sql("""
                        INSERT INTO reports (reporter_id, target_type, target_id, community_id, reason, details, status, created_at)
                        VALUES (:reporter, :type, :target, :community, :reason, :details, 'OPEN', :now)
                        ON DUPLICATE KEY UPDATE reporter_id = reporter_id""")
                .param("reporter", reporterId).param("type", kind.name()).param("target", targetId)
                .param("community", target.communityId()).param("reason", reason.name())
                .param("details", details == null || details.isBlank() ? null : details.trim())
                .param("now", LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)).update();
        return jdbc.sql(VIEW_SELECT + " WHERE r.reporter_id = :reporter AND r.target_type = :type AND r.target_id = :target")
                .param("reporter", reporterId).param("type", kind.name()).param("target", targetId)
                .query(ReportService::map).single();
    }

    public ReportPage list(String slug, long actorId, Status status, int page, int size) {
        Community community = communities.findBySlug(slug).filter(c -> !c.isDeleted())
                .orElseThrow(() -> new ResourceNotFoundException("Community not found."));
        requireLeader(community.getId(), actorId);
        List<ReportView> rows = jdbc.sql(VIEW_SELECT + " WHERE r.community_id = :c AND r.status = :status ORDER BY r.id DESC LIMIT :limit OFFSET :offset")
                .param("c", community.getId()).param("status", status.name())
                .param("limit", size + 1).param("offset", (long) page * size)
                .query(ReportService::map).list();
        boolean hasNext = rows.size() > size;
        return new ReportPage(hasNext ? rows.subList(0, size) : rows, page, size, hasNext);
    }

    /** DISMISS closes the report; REMOVE removes the post or comment (and closes every open report of it as ACTIONED). Only an OPEN report can be resolved (409 otherwise). */
    @Transactional
    public ReportView resolve(long reportId, long actorId, Action action) {
        record Row(long communityId, TargetKind kind, long targetId, Status status) {
        }
        Row row = jdbc.sql("SELECT community_id, target_type, target_id, status FROM reports WHERE id = :id FOR UPDATE").param("id", reportId)
                .query((rs, n) -> new Row(rs.getLong("community_id"), TargetKind.valueOf(rs.getString("target_type")),
                        rs.getLong("target_id"), Status.valueOf(rs.getString("status"))))
                .optional().orElseThrow(() -> new ResourceNotFoundException("Report not found."));
        requireLeader(row.communityId(), actorId);
        if (row.status() != Status.OPEN) {
            throw new ConflictException("Already resolved", "This report has already been resolved.");
        }
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        if (action == Action.DISMISS) {
            jdbc.sql("UPDATE reports SET status = 'DISMISSED', resolved_by = :actor, resolved_at = :now WHERE id = :id")
                    .param("actor", actorId).param("now", now).param("id", reportId).update();
        } else {
            if (row.kind() == TargetKind.POST) {
                moderation.removePost(row.targetId(), actorId);
            } else {
                moderation.removeComment(row.targetId(), actorId);
            }
            jdbc.sql("UPDATE reports SET status = 'ACTIONED', resolved_by = :actor, resolved_at = :now WHERE target_type = :type AND target_id = :target AND status = 'OPEN'")
                    .param("actor", actorId).param("now", now).param("type", row.kind().name()).param("target", row.targetId()).update();
        }
        return jdbc.sql(VIEW_SELECT + " WHERE r.id = :id").param("id", reportId).query(ReportService::map).single();
    }

    private void requireLeader(long communityId, long actorId) {
        if (members.find(communityId, actorId).filter(Membership::isLeader).isEmpty()) {
            throw new ForbiddenException("Only the owner or an admin can see and resolve reports.");
        }
    }

    private static ReportView map(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        long id = rs.getLong("id");
        long targetId = rs.getLong("target_id");
        long post = rs.getLong("post_id");
        Long postId = rs.wasNull() ? null : post;
        return new ReportView(id, TargetKind.valueOf(rs.getString("target_type")), targetId,
                postId, Reason.valueOf(rs.getString("reason")), rs.getString("details"),
                Status.valueOf(rs.getString("status")), rs.getString("reporter"),
                rs.getObject("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC), rs.getString("excerpt"));
    }
}
