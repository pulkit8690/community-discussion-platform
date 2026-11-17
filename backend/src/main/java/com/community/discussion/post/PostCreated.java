package com.community.discussion.post;

/**
 * Published inside the post-creating transaction, after the post and its outbox row are inserted.
 * The Week 2 feed-cache invalidation will listen for it with AFTER_COMMIT; tests use it to inject a
 * failure at the last possible moment of the transaction.
 */
public record PostCreated(long postId, long communityId) {
}
