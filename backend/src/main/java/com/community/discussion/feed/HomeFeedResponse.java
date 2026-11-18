package com.community.discussion.feed;

import java.util.List;

/** The Home feed. {@code personalised} is false when the viewer has joined nothing and this is the public feed instead. */
public record HomeFeedResponse(List<FeedItem> items, int page, int size, boolean hasNext, boolean personalised) {

    static HomeFeedResponse of(FeedResponse feed, boolean personalised) {
        return new HomeFeedResponse(feed.items(), feed.page(), feed.size(), feed.hasNext(), personalised);
    }
}
