package com.community.discussion.answer;

import java.time.Instant;

/** One cited post. {@code n} is the number used by the [n] markers in the final answer text. No body text, no votes. */
public record AnswerSource(int n, long postId, String title, String communitySlug, String authorName, Instant createdAt) {
}
