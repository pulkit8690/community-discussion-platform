package com.community.discussion.post;

import java.time.Instant;

/** authorId only: never the email or any other user field. */
public record PostResponse(long id, long communityId, long authorId, String title, String body, int score,
                           Instant createdAt) {

    static PostResponse from(Post p) {
        return new PostResponse(p.getId(), p.getCommunityId(), p.getAuthorId(), p.getTitle(), p.getBody(),
                p.getScore(), p.getCreatedAt());
    }
}
