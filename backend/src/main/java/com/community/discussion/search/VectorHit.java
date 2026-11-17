package com.community.discussion.search;

/** One Qdrant match: the post id from the point payload and the cosine similarity. */
public record VectorHit(long postId, double similarity) {
}
