package com.community.discussion.feed;

import com.community.discussion.community.CommunityDeleted;
import com.community.discussion.post.PostCreated;
import com.community.discussion.post.PostDeleted;
import com.community.discussion.post.PostRemoved;
import com.community.discussion.post.PostUpdated;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Deletes the community's cached first page AFTER the post's transaction has committed. A rolled-back post never
 * fires this, so a failed create cannot evict a good page. Votes deliberately do not: scores on the feed may be
 * up to 45 s stale (ADR-2), and evicting on every vote would make the hottest page a permanent miss.
 *
 * <p>Known, accepted race: a feed request that read MySQL just before the commit can write its (now stale) page
 * just after this delete; the 45 s TTL bounds that.
 */
@Component
class FeedCacheInvalidator {

    private final FeedCache cache;

    FeedCacheInvalidator(FeedCache cache) {
        this.cache = cache;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onPostCreated(PostCreated event) {
        cache.evict(event.communityId());
    }

    /** A deleted post must leave the cached page; a rolled-back delete never fires this. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onPostDeleted(PostDeleted event) {
        cache.evict(event.communityId());
    }

    /** An edited body is in the cached preview, so the page is evicted (a rolled-back edit never fires this). */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onPostUpdated(PostUpdated event) {
        cache.evict(event.communityId());
    }

    /** A post removed by a moderator must leave the cached page. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onPostRemoved(PostRemoved event) {
        cache.evict(event.communityId());
    }

    /** The feed endpoint already answers 404 for a deleted community before it reads the cache; this just frees the key. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onCommunityDeleted(CommunityDeleted event) {
        cache.evict(event.communityId());
    }
}
