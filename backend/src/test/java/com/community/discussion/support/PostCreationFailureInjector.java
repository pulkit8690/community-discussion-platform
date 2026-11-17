package com.community.discussion.support;

import com.community.discussion.post.PostCreated;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Test-only. {@code PostService.create} publishes {@link PostCreated} after the post row and the outbox row are
 * inserted and before the transaction commits. While {@link #failNext} is set, this synchronous listener throws,
 * which is the "forced exception after the insert, inside the transaction" the atomicity test needs.
 * Off by default, so it does nothing in any other test. It lives in the test source tree and is not in the app.
 */
@Component
public class PostCreationFailureInjector {

    public static final AtomicBoolean failNext = new AtomicBoolean(false);

    @EventListener
    void onPostCreated(PostCreated event) {
        if (failNext.get()) {
            throw new IllegalStateException("injected failure after the post and outbox inserts");
        }
    }
}
