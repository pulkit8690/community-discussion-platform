package com.community.discussion.post;

/**
 * Published inside the post-deleting transaction, after the soft delete and its post.deleted outbox row. The feed
 * cache is evicted for it AFTER_COMMIT (a rolled-back delete evicts nothing); tests inject a failure at BEFORE_COMMIT.
 */
public record PostDeleted(long postId, long communityId) {
}
