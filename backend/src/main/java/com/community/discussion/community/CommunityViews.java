package com.community.discussion.community;

import com.community.discussion.user.UserDirectory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Builds CommunityResponse objects for a viewer, a handful of queries for a whole list (never one per community). */
@Component
public class CommunityViews {

    private final CommunityMembers members;
    private final UserDirectory users;

    public CommunityViews(CommunityMembers members, UserDirectory users) {
        this.members = members;
        this.users = users;
    }

    /** One community with its full public info (also for a private one: this is what a non-member sees before asking to join). */
    public CommunityResponse one(Community community, Long viewerId) {
        return build(List.of(community), viewerId, false).getFirst();
    }

    /** A list; a private community the viewer is not an active member of is reduced to its name. */
    public List<CommunityResponse> list(List<Community> communities, Long viewerId) {
        return build(communities, viewerId, true);
    }

    private List<CommunityResponse> build(List<Community> communities, Long viewerId, boolean hidePrivateDetails) {
        List<Long> ids = communities.stream().map(Community::getId).toList();
        Map<Long, String> owners = users.usernamesOf(communities.stream().map(Community::getOwnerId)
                .filter(Objects::nonNull).distinct().toList());
        Map<Long, Integer> counts = members.activeCounts(ids);
        Map<Long, List<String>> leaders = members.leaderNames(ids);
        Map<Long, Membership> mine = viewerId == null ? Map.of() : members.forUser(viewerId, ids);

        List<CommunityResponse> result = new ArrayList<>();
        for (Community c : communities) {
            Membership own = mine.get(c.getId());
            boolean nameOnly = hidePrivateDetails && c.isPrivate() && (own == null || !own.isActive());
            if (nameOnly) {
                result.add(new CommunityResponse(c.getId(), c.getSlug(), c.getName(), null, c.getCreatedAt(), null, null,
                        c.getVisibility(), null, List.of(), own));
            } else {
                result.add(new CommunityResponse(c.getId(), c.getSlug(), c.getName(), c.getDescription(), c.getCreatedAt(),
                        c.getOwnerId(), c.getOwnerId() == null ? null : owners.get(c.getOwnerId()), c.getVisibility(),
                        counts.getOrDefault(c.getId(), 0), leaders.getOrDefault(c.getId(), List.of()), own));
            }
        }
        return result;
    }
}
