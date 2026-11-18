package com.community.discussion.post;

/**
 * THE visibility predicate for post content, and the only place that decides who may see what. Every query that returns
 * posts to a reader (the thread, search hydration, the search fallback, and any listing added later) takes its SQL from
 * here, and the services that accept or change post and comment data go through {@code CommunityAccess}, which applies
 * the same rule in Java. A post is visible to a viewer when
 * <ul>
 *   <li>neither it nor its community has been deleted, and the post was not removed by a moderator, and</li>
 *   <li>its community is PUBLIC, or the viewer is an ACTIVE member of it (a PENDING request is not a member).</li>
 * </ul>
 *
 * <p>The fragments assume the aliases {@code p} (posts) and {@code c} (communities, joined on p.community_id) and bind
 * the named parameter {@code :viewer}, which callers fill with {@link #viewerParam(Long)} (an anonymous reader is -1,
 * which is no user, so the membership test never matches).
 */
public final class PostVisibility {

    private PostVisibility() {
    }

    /** The community of alias {@code c} is not deleted and the viewer may read it. */
    public static final String READABLE_COMMUNITY = "c.deleted_at IS NULL AND (c.visibility = 'PUBLIC' OR EXISTS ("
            + "SELECT 1 FROM community_members vm WHERE vm.community_id = c.id AND vm.user_id = :viewer AND vm.status = 'ACTIVE'))";

    /** The full predicate for a post of alias {@code p}: not deleted, in a readable community. */
    public static String where() {
        return "p.deleted_at IS NULL AND p.removed_at IS NULL AND " + READABLE_COMMUNITY;
    }

    /** The value to bind to {@code :viewer}. */
    public static long viewerParam(Long viewerId) {
        return viewerId == null ? -1L : viewerId;
    }
}
