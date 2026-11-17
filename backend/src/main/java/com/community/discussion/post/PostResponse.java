package com.community.discussion.post;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

/**
 * Authors are shown as authorId and authorName (the username): never the email or any other user field.
 *
 * <p>A soft-deleted post keeps its id, community, title, score and time, but {@code body}, {@code authorId} and
 * {@code authorName} are null (written as explicit nulls) and {@code deleted} is true.
 * {@code myVote} (1, -1, or 0 for no vote) is present only on a thread request that carried a valid token; it is
 * omitted for anonymous callers and on create responses.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PostResponse(long id, long communityId,
                           @JsonInclude(JsonInclude.Include.ALWAYS) Long authorId,
                           @JsonInclude(JsonInclude.Include.ALWAYS) String authorName,
                           String title,
                           @JsonInclude(JsonInclude.Include.ALWAYS) String body,
                           int score, Instant createdAt, boolean deleted, Integer myVote) {

    /** Builds the response, hiding everything about the author and the text when the post is deleted. */
    static PostResponse of(long id, long communityId, Long authorId, String authorName, String title, String body,
                           int score, Instant createdAt, boolean deleted) {
        return deleted
                ? new PostResponse(id, communityId, null, null, title, null, score, createdAt, true, null)
                : new PostResponse(id, communityId, authorId, authorName, title, body, score, createdAt, false, null);
    }

    static PostResponse from(Post p, String authorName) {
        return of(p.getId(), p.getCommunityId(), p.getAuthorId(), authorName, p.getTitle(), p.getBody(), p.getScore(),
                p.getCreatedAt(), p.isDeleted());
    }

    PostResponse withMyVote(int vote) {
        return new PostResponse(id, communityId, authorId, authorName, title, body, score, createdAt, deleted, vote);
    }
}
