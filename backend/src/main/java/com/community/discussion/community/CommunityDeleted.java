package com.community.discussion.community;

/** Published inside the deleting transaction; the community feed key is evicted AFTER_COMMIT. */
public record CommunityDeleted(long communityId) {
}
