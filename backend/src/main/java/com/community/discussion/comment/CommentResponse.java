package com.community.discussion.comment;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

/**
 * authorId and authorName (the username) only: never the email or any other user field. {@code parentId} is null
 * for a top-level comment. A soft-deleted comment stays in the tree with {@code body}, {@code authorId} and
 * {@code authorName} null (explicit nulls) and {@code deleted} true. {@code myVote} is present only on a thread
 * request with a valid token (see PostResponse).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CommentResponse(long id, long postId, Long parentId,
                              @JsonInclude(JsonInclude.Include.ALWAYS) Long authorId,
                              @JsonInclude(JsonInclude.Include.ALWAYS) String authorName,
                              @JsonInclude(JsonInclude.Include.ALWAYS) String body,
                              int score, Instant createdAt, boolean deleted, Integer myVote) {

    /** Builds the response, hiding the author and the text when the comment is deleted. */
    public static CommentResponse of(long id, long postId, Long parentId, Long authorId, String authorName, String body,
                                     int score, Instant createdAt, boolean deleted) {
        return deleted
                ? new CommentResponse(id, postId, parentId, null, null, null, score, createdAt, true, null)
                : new CommentResponse(id, postId, parentId, authorId, authorName, body, score, createdAt, false, null);
    }

    static CommentResponse from(Comment c, String authorName) {
        return of(c.getId(), c.getPostId(), c.getParentId(), c.getAuthorId(), authorName, c.getBody(), c.getScore(),
                c.getCreatedAt(), c.isDeleted());
    }

    public CommentResponse withMyVote(int vote) {
        return new CommentResponse(id, postId, parentId, authorId, authorName, body, score, createdAt, deleted, vote);
    }
}
