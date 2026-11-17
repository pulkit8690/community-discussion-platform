package com.community.discussion.comment;

import java.time.Instant;

/** authorId only: never the email or any other user field. {@code parentId} is null for a top-level comment. */
public record CommentResponse(long id, long postId, Long parentId, long authorId, String body, int score,
                              Instant createdAt) {

    static CommentResponse from(Comment c) {
        return new CommentResponse(c.getId(), c.getPostId(), c.getParentId(), c.getAuthorId(), c.getBody(),
                c.getScore(), c.getCreatedAt());
    }
}
