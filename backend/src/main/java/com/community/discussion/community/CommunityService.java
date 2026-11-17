package com.community.discussion.community;

import com.community.discussion.common.BadInputException;
import com.community.discussion.common.ConflictException;
import com.community.discussion.common.ForbiddenException;
import com.community.discussion.common.ResourceNotFoundException;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Set;

@Service
public class CommunityService {

    /** Slugs that would collide with front-end routes or read as system pages. */
    static final Set<String> RESERVED_SLUGS = Set.of(
            "all", "popular", "home", "new", "create", "submit", "search", "login", "register");

    private static final int MYSQL_DUPLICATE_ENTRY = 1062;
    private static final String SLUG_UNIQUE_KEY = "uq_communities_slug";

    private final CommunityRepository communities;
    private final CommunityMembers members;
    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public CommunityService(CommunityRepository communities, CommunityMembers members, JdbcClient jdbc, ApplicationEventPublisher events, Clock clock) {
        this.communities = communities;
        this.members = members;
        this.jdbc = jdbc;
        this.events = events;
        this.clock = clock;
    }

    /**
     * Creates a community owned by the caller. There is no "does it exist?" pre-check: the unique key on the slug is
     * the only race-free answer, so concurrent creates of one slug end as one success and the rest 409. A DELETED
     * community still holds its slug (the row is kept), so re-creating it is a 409 too.
     */
    @Transactional
    public Community create(String slug, String name, String description, Visibility visibility, long ownerId) {
        if (RESERVED_SLUGS.contains(slug)) {
            throw new BadInputException("slug", "is reserved");
        }
        try {
            Instant now = clock.instant();
            Community created = communities.save(new Community(slug, name.trim(), blankToNull(description), ownerId,
                    visibility == null ? Visibility.PUBLIC : visibility, now));
            // the creator is the OWNER, in the same transaction: a community never exists without its owner row
            members.join(created.getId(), ownerId, MemberRole.OWNER, MemberStatus.ACTIVE, now);
            return created;
        } catch (DataIntegrityViolationException e) {
            if (isDuplicateSlug(e)) {
                throw new ConflictException("Slug taken",
                        "A community with this slug already exists (a deleted community keeps its slug reserved).");
            }
            throw e;
        }
    }

    /**
     * Soft delete by the owner only. Unknown or already deleted: 404. Seeded (no owner) or someone else's: 403.
     * The row and slug are kept; the feed cache is evicted after the commit.
     */
    @Transactional
    public void delete(String slug, long userId) {
        Community community = communities.findBySlug(slug)
                .filter(c -> !c.isDeleted())
                .orElseThrow(() -> new ResourceNotFoundException("Community not found."));
        if (community.getOwnerId() == null || community.getOwnerId() != userId) {
            throw new ForbiddenException("Only the owner can delete this community.");
        }
        int changed = jdbc.sql("UPDATE communities SET deleted_at = :now WHERE id = :id AND deleted_at IS NULL")
                .param("now", LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC))
                .param("id", community.getId()).update();
        if (changed == 0) {
            throw new ResourceNotFoundException("Community not found."); // a concurrent delete won
        }
        events.publishEvent(new CommunityDeleted(community.getId()));
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.trim();
    }

    private static boolean isDuplicateSlug(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql && sql.getErrorCode() == MYSQL_DUPLICATE_ENTRY
                    && sql.getMessage() != null && sql.getMessage().contains(SLUG_UNIQUE_KEY)) {
                return true;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return false;
    }
}
