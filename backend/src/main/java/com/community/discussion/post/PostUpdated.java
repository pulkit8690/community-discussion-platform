package com.community.discussion.post;

/**
 * Published inside the post-editing transaction, after the new body and its post.updated outbox row were written. The feed
 * cache is evicted for it AFTER_COMMIT (a rolled-back edit evicts nothing); tests inject a failure at BEFORE_COMMIT.
 */
public record PostUpdated(long postId, long communityId) {
}
