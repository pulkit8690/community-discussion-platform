package com.community.discussion.comment;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;

/**
 * A top-level comment with its replies, as shown on a post page. A deleted or removed comment keeps its replies; its body and
 * author are null (see CommentResponse). {@code myVote}: see PostResponse.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ThreadComment(long id, long postId,
                            @JsonInclude(JsonInclude.Include.ALWAYS) Long authorId,
                            @JsonInclude(JsonInclude.Include.ALWAYS) String authorName,
                            @JsonInclude(JsonInclude.Include.ALWAYS) String body,
                            int score, Instant createdAt, boolean deleted, boolean removed, Instant editedAt, Integer myVote,
                            List<CommentResponse> replies) {
}
