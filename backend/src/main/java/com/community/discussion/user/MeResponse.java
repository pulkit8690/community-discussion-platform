package com.community.discussion.user;

import java.time.Instant;

/** The current user. Deliberately has no password or hash field. */
public record MeResponse(Long id, String email, Instant createdAt) {

    static MeResponse from(User user) {
        return new MeResponse(user.getId(), user.getEmail(), user.getCreatedAt());
    }
}
