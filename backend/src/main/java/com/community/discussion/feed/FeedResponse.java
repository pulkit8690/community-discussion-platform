package com.community.discussion.feed;

import java.util.List;

public record FeedResponse(List<FeedItem> items, int page, int size, boolean hasNext) {
}
