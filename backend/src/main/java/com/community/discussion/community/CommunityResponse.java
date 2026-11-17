package com.community.discussion.community;

import java.time.Instant;

/** ownerId and ownerName are null for the seeded communities, which nobody owns and nobody can delete through the API. */
public record CommunityResponse(long id, String slug, String name, String description, Instant createdAt,
                                Long ownerId, String ownerName) {

    static CommunityResponse from(Community c, String ownerName) {
        return new CommunityResponse(c.getId(), c.getSlug(), c.getName(), c.getDescription(), c.getCreatedAt(),
                c.getOwnerId(), ownerName);
    }
}
