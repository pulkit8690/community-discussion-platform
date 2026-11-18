package com.community.discussion.feed;

import java.time.Instant;

/** One row of the feed. authorId only: never the email or any other user field. */
public record FeedItem(long id, String title, String bodyPreview, int score, long authorId, String authorName,
                       long communityId, Instant createdAt, long commentCount, String communitySlug) {
}
