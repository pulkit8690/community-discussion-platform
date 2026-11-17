package com.community.discussion.comment;

import java.time.Instant;
import java.util.List;

/** A top-level comment with its replies, as shown on a post page. */
public record ThreadComment(long id, long postId, long authorId, String body, int score, Instant createdAt,
                            List<CommentResponse> replies) {
}
