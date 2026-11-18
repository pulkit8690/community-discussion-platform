package com.community.discussion.support;

import com.community.discussion.post.PostCreated;
import com.community.discussion.post.PostDeleted;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Test-only. {@code PostService.create} publishes {@link PostCreated}, and {@code PostService.delete} publishes
 * {@link PostDeleted}, after their rows are written. While {@link #failNext} (create) or {@link #failNextDelete} (delete)
 * is set, this BEFORE_COMMIT listener throws while the transaction is committing, which is the "forced exception after
 * the writes, inside the transaction" the atomicity and cache tests need.
 * It has to run at commit time rather than as a plain listener: a plain listener that throws aborts the event
 * publication itself, so the AFTER_COMMIT/AFTER_COMPLETION cache listener would never even be registered and a
 * rollback test could not tell AFTER_COMMIT from AFTER_COMPLETION.
 * Off by default, so it does nothing in any other test. It lives in the test source tree and is not in the app.
 */
@Component
public class PostCreationFailureInjector {

    public static final AtomicBoolean failNext = new AtomicBoolean(false);
    public static final AtomicBoolean failNextDelete = new AtomicBoolean(false);
    public static final AtomicBoolean failNextEdit = new AtomicBoolean(false);
    public static final AtomicBoolean failNextRemoval = new AtomicBoolean(false);

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    void onPostCreated(PostCreated event) {
        if (failNext.get()) {
            throw new IllegalStateException("injected failure after the post and outbox inserts");
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    void onPostUpdated(com.community.discussion.post.PostUpdated event) {
        if (failNextEdit.get()) {
            throw new IllegalStateException("injected failure after the edit and its outbox row");
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    void onPostRemoved(com.community.discussion.post.PostRemoved event) {
        if (failNextRemoval.get()) {
            throw new IllegalStateException("injected failure after the removal and its outbox row");
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    void onPostDeleted(PostDeleted event) {
        if (failNextDelete.get()) {
            throw new IllegalStateException("injected failure after the soft delete and its outbox row");
        }
    }
}
