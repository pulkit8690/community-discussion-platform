package com.community.discussion.comment;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;

/** A top-level comment with its replies, as shown on a post page. {@code myVote}: see PostResponse. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ThreadComment(long id, long postId, long authorId, String body, int score, Instant createdAt,
                            Integer myVote, List<CommentResponse> replies) {
}
