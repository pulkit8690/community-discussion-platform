package com.community.discussion.answer;

import java.time.Instant;

/**
 * A post chosen as context, numbered {@code n} (1-based) in the order it is shown to the model. Only ever built from posts
 * that passed the anonymous visibility predicate (public community, not deleted, not removed).
 */
public record AnswerCandidate(int n, long postId, String title, String communitySlug, String authorName, Instant createdAt,
                              String body) {

    AnswerSource toSource(int newNumber) {
        return new AnswerSource(newNumber, postId, title, communitySlug, authorName, createdAt);
    }
}
