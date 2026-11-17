package com.community.discussion.auth;

import java.time.Instant;

/** What registration returns. There is deliberately no password or hash field anywhere. */
public record RegisterResponse(Long id, String email, String username, Instant createdAt) {
}
