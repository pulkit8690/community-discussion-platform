package com.community.discussion.feed;

import com.community.discussion.post.PostCreated;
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
}
