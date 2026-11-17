package com.community.discussion.community;

import com.community.discussion.common.ResourceNotFoundException;
import org.springframework.stereotype.Component;

/**
 * THE authorization rule for community content, in Java; its SQL twin is {@code PostVisibility}. Every service that returns or
 * accepts post, comment or vote data asks here, so there is one place that says who may see and write what:
 *
 * <ul>
 *   <li><b>PUBLIC</b>: anyone reads; any logged-in user may post, comment and vote (joining is not required).</li>
 *   <li><b>PRIVATE</b>: only ACTIVE members read or write (a PENDING request is not a member).</li>
 *   <li>A non-member of a private community: addressed by slug (feed, creating a post) the answer is a 403 that carries the
 *       community's public info; addressed by a post or comment id (thread, comment, reply, vote, delete) it is a 404, so the
 *       API never confirms that a private post exists.</li>
 * </ul>
 * Deleted communities are 404 everywhere, before this is consulted.
 */
@Component
public class CommunityAccess {

    private final CommunityMembers members;
    private final CommunityViews views;

    public CommunityAccess(CommunityMembers members, CommunityViews views) {
        this.members = members;
        this.views = views;
    }

    public boolean canRead(Community community, Long viewerId) {
        return !community.isPrivate() || (viewerId != null && members.isActive(community.getId(), viewerId));
    }

    /** For anything addressed by a post or comment id: a viewer who may not read the community gets a 404. */
    public void requireReadOrNotFound(Community community, Long viewerId, String notFoundMessage) {
        if (!canRead(community, viewerId)) {
            throw new ResourceNotFoundException(notFoundMessage);
        }
    }

    /** For things addressed by the community slug (the feed, creating a post): a 403 with the community's public info. */
    public void requireReadOrPrivate(Community community, Long viewerId) {
        if (!canRead(community, viewerId)) {
            throw new PrivateCommunityException(views.one(community, viewerId));
        }
    }
}
