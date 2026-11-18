package com.community.discussion.post;

/**
 * Published inside the moderator-removal transaction, after the post was marked removed and its post.deleted outbox row was
 * written. Like {@link PostDeleted}: the cached feed page is evicted AFTER_COMMIT, and a rolled-back removal evicts nothing.
 */
public record PostRemoved(long postId, long communityId) {
}
