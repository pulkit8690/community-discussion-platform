package com.community.discussion.post;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

/**
 * Authors are shown as authorId and authorName (the username): never the email or any other user field.
 *
 * <p>A soft-deleted post (the author deleted it) and a REMOVED post (a moderator removed it) both keep their id, community,
 * title, score and time, but {@code body}, {@code authorId} and {@code authorName} are null (written as explicit nulls).
 * {@code deleted} or {@code removed} is true, so a client can show "[deleted]" or "[removed]".
 * {@code editedAt} is present only after the body was edited. {@code myVote} (1, -1, or 0 for no vote) is present only on a
 * thread request that carried a valid token; it is omitted for anonymous callers and on create responses.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PostResponse(long id, long communityId,
                           @JsonInclude(JsonInclude.Include.ALWAYS) Long authorId,
                           @JsonInclude(JsonInclude.Include.ALWAYS) String authorName,
                           String title,
                           @JsonInclude(JsonInclude.Include.ALWAYS) String body,
                           int score, Instant createdAt, boolean deleted, boolean removed, Instant editedAt, Integer myVote) {

    /** Builds the response, hiding everything about the author and the text when the post is deleted or removed. */
    static PostResponse of(long id, long communityId, Long authorId, String authorName, String title, String body,
                           int score, Instant createdAt, boolean deleted, boolean removed, Instant editedAt) {
        return deleted || removed
                ? new PostResponse(id, communityId, null, null, title, null, score, createdAt, deleted, removed, null, null)
                : new PostResponse(id, communityId, authorId, authorName, title, body, score, createdAt, false, false, editedAt, null);
    }

    static PostResponse from(Post p, String authorName) {
        return of(p.getId(), p.getCommunityId(), p.getAuthorId(), authorName, p.getTitle(), p.getBody(), p.getScore(),
                p.getCreatedAt(), p.isDeleted(), p.isRemoved(), p.getEditedAt());
    }

    PostResponse withMyVote(int vote) {
        return new PostResponse(id, communityId, authorId, authorName, title, body, score, createdAt, deleted, removed, editedAt, vote);
    }
}
