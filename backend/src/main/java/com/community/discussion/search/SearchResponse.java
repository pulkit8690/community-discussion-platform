package com.community.discussion.search;

import java.util.List;

/** {@code servedBy} is "vector" or "fulltext" (the keyword fallback). */
public record SearchResponse(List<SearchResult> results, String servedBy) {
}
