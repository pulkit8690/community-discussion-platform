package com.community.discussion.comment;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

/**
 * authorId only: never the email or any other user field. {@code parentId} is null for a top-level comment.
 * {@code myVote} is present only on a thread request with a valid token (see PostResponse).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CommentResponse(long id, long postId, Long parentId, long authorId, String body, int score,
                              Instant createdAt, Integer myVote) {

    static CommentResponse from(Comment c) {
        return new CommentResponse(c.getId(), c.getPostId(), c.getParentId(), c.getAuthorId(), c.getBody(),
                c.getScore(), c.getCreatedAt(), null);
    }

    public CommentResponse withMyVote(int vote) {
        return new CommentResponse(id, postId, parentId, authorId, body, score, createdAt, vote);
    }
}
