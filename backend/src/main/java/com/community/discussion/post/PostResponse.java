package com.community.discussion.post;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

/**
 * authorId only: never the email or any other user field. {@code myVote} (1, -1, or 0 for no vote) is present only
 * on a thread request that carried a valid token; it is omitted for anonymous callers and on create responses.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PostResponse(long id, long communityId, long authorId, String title, String body, int score,
                           Instant createdAt, Integer myVote) {

    static PostResponse from(Post p) {
        return new PostResponse(p.getId(), p.getCommunityId(), p.getAuthorId(), p.getTitle(), p.getBody(),
                p.getScore(), p.getCreatedAt(), null);
    }

    PostResponse withMyVote(int vote) {
        return new PostResponse(id, communityId, authorId, title, body, score, createdAt, vote);
    }
}
