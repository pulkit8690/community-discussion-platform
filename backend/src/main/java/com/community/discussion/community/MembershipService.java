package com.community.discussion.community;

import com.community.discussion.common.BadInputException;
import com.community.discussion.common.ConflictException;
import com.community.discussion.common.ForbiddenException;
import com.community.discussion.common.ResourceNotFoundException;
import com.community.discussion.user.UserDirectory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.List;

/**
 * Joining, leaving and managing the members of a community. Who may do what:
 *
 * <table>
 *   <tr><td>join / leave</td><td>any logged-in user (leave: not the OWNER)</td></tr>
 *   <tr><td>list join requests, approve or reject, list members</td><td>OWNER or ADMIN</td></tr>
 *   <tr><td>remove a member</td><td>OWNER: anyone but themselves. ADMIN: only plain MEMBERs</td></tr>
 *   <tr><td>change a role</td><td>OWNER only; the target must be an ACTIVE member, not the owner</td></tr>
 * </table>
 * A deleted community answers 404 to all of it. Nothing here returns an email, only usernames.
 */
@Service
public class MembershipService {

    public record MemberView(String username, MemberRole role, java.time.Instant since) {
    }

    public record JoinRequestView(String username, java.time.Instant requestedAt) {
    }

    public enum Decision {
        APPROVE, REJECT
    }

    private final CommunityRepository communities;
    private final CommunityMembers members;
    private final UserDirectory users;
    private final Clock clock;

    public MembershipService(CommunityRepository communities, CommunityMembers members, UserDirectory users, Clock clock) {
        this.communities = communities;
        this.members = members;
        this.users = users;
        this.clock = clock;
    }

    /**
     * Idempotent and race-safe: a PUBLIC community makes the caller an ACTIVE member at once; a PRIVATE one records a PENDING
     * request. Asking again changes nothing (the first row stays). The community's owner already has a row, so it is unchanged too.
     */
    public Membership join(String slug, long userId) {
        Community community = live(slug);
        MemberStatus status = community.isPrivate() ? MemberStatus.PENDING : MemberStatus.ACTIVE;
        return members.join(community.getId(), userId, MemberRole.MEMBER, status, clock.instant());
    }

    /** Leaves, or cancels a pending request. The OWNER cannot leave (409); having no row is fine (204). */
    public void leave(String slug, long userId) {
        Community community = live(slug);
        members.find(community.getId(), userId).ifPresent(m -> {
            if (m.role() == MemberRole.OWNER) {
                throw new ConflictException("Owner cannot leave", "The owner cannot leave their community. Delete it instead.");
            }
            members.delete(community.getId(), userId);
        });
    }

    public List<JoinRequestView> joinRequests(String slug, long actorId) {
        Community community = live(slug);
        requireLeader(community, actorId, "Only the owner or an admin can see join requests.");
        return members.list(community.getId(), MemberStatus.PENDING).stream()
                .map(m -> new JoinRequestView(m.username(), m.since())).toList();
    }

    public void decide(String slug, String username, Decision decision, long actorId) {
        Community community = live(slug);
        requireLeader(community, actorId, "Only the owner or an admin can answer join requests.");
        long targetId = idOf(username, "No pending request from this user.");
        boolean changed = decision == Decision.APPROVE ? members.approve(community.getId(), targetId) : members.reject(community.getId(), targetId);
        if (!changed) {
            throw new ResourceNotFoundException("No pending request from this user.");
        }
    }

    public List<MemberView> members(String slug, long actorId) {
        Community community = live(slug);
        requireLeader(community, actorId, "Only the owner or an admin can list the members.");
        return members.list(community.getId(), MemberStatus.ACTIVE).stream()
                .map(m -> new MemberView(m.username(), m.role(), m.since())).toList();
    }

    public void removeMember(String slug, String username, long actorId) {
        Community community = live(slug);
        Membership actor = requireLeader(community, actorId, "Only the owner or an admin can remove members.");
        long targetId = idOf(username, "Member not found.");
        Membership target = members.find(community.getId(), targetId).filter(Membership::isActive)
                .orElseThrow(() -> new ResourceNotFoundException("Member not found."));
        if (targetId == actorId && actor.role() == MemberRole.OWNER) {
            throw new ConflictException("Owner cannot be removed", "The owner cannot be removed from their community.");
        }
        if (actor.role() == MemberRole.ADMIN && target.role() != MemberRole.MEMBER) {
            throw new ForbiddenException("An admin can only remove plain members.");
        }
        if (target.role() == MemberRole.OWNER) {
            throw new ConflictException("Owner cannot be removed", "The owner cannot be removed from their community.");
        }
        members.delete(community.getId(), targetId);
    }

    public MemberView changeRole(String slug, String username, MemberRole role, long actorId) {
        if (role == MemberRole.OWNER) {
            throw new BadInputException("role", "must be ADMIN or MEMBER");
        }
        Community community = live(slug);
        Membership actor = requireLeader(community, actorId, "Only the owner can change roles.");
        if (actor.role() != MemberRole.OWNER) {
            throw new ForbiddenException("Only the owner can change roles.");
        }
        long targetId = idOf(username, "Member not found.");
        Membership target = members.find(community.getId(), targetId)
                .orElseThrow(() -> new ResourceNotFoundException("Member not found."));
        if (!target.isActive()) {
            throw new ConflictException("Not a member", "This user has only asked to join; approve the request first.");
        }
        if (target.role() == MemberRole.OWNER) {
            throw new ConflictException("Owner role is fixed", "The owner's role cannot be changed.");
        }
        members.changeRole(community.getId(), targetId, role);
        return members.list(community.getId(), MemberStatus.ACTIVE).stream()
                .filter(m -> m.userId() == targetId).findFirst()
                .map(m -> new MemberView(m.username(), m.role(), m.since())).orElseThrow();
    }

    private Community live(String slug) {
        return communities.findBySlug(slug).filter(c -> !c.isDeleted())
                .orElseThrow(() -> new ResourceNotFoundException("Community not found."));
    }

    private Membership requireLeader(Community community, long actorId, String message) {
        return members.find(community.getId(), actorId).filter(Membership::isLeader)
                .orElseThrow(() -> new ForbiddenException(message));
    }

    private long idOf(String username, String notFound) {
        Long id = users.idOf(username);
        if (id == null) {
            throw new ResourceNotFoundException(notFound);
        }
        return id;
    }
}
