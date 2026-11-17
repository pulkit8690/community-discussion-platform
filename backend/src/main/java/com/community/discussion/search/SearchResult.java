package com.community.discussion.search;

import java.time.Instant;

/**
 * One search result. {@code score} is the post vote score (as in the feed); {@code similarity} is how well it matched:
 * the cosine similarity on the vector path, the MySQL relevance on the keyword fallback (the two scales are not comparable).
 */
public record SearchResult(long id, String title, String bodyPreview, int score, String communitySlug, String authorName,
                           Instant createdAt, long commentCount, double similarity) {

    SearchResult withSimilarity(double value) {
        return new SearchResult(id, title, bodyPreview, score, communitySlug, authorName, createdAt, commentCount, value);
    }
}
