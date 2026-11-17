package com.community.discussion.community;

import java.time.Instant;

public record CommunityResponse(long id, String slug, String name, String description, Instant createdAt) {

    static CommunityResponse from(Community c) {
        return new CommunityResponse(c.getId(), c.getSlug(), c.getName(), c.getDescription(), c.getCreatedAt());
    }
}
