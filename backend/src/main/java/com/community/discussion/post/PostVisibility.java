package com.community.discussion.post;

/**
 * THE visibility predicate for post content. Every query that returns posts to a reader (search hydration, the search
 * fallback, and later any listing) takes its WHERE fragment from here, so "who may see a post" is decided in one place.
 * Today a post is visible when neither it nor its community has been deleted; Phase 4 adds private-community
 * membership here and nowhere else.
 *
 * <p>The fragment assumes the aliases {@code p} (posts) and {@code c} (communities, joined on p.community_id).
 */
public final class PostVisibility {

    private PostVisibility() {
    }

    public static String where() {
        return "p.deleted_at IS NULL AND c.deleted_at IS NULL";
    }
}
