package com.community.discussion.outbox;

import java.time.Instant;

/** The {@code post.created} event body: {postId, communityId, title, body, createdAt}. */
public record PostCreatedPayload(long postId, long communityId, String title, String body, Instant createdAt) {
}
