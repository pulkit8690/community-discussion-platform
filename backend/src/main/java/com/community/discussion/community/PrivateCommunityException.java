package com.community.discussion.community;

/**
 * The caller is not an active member of a PRIVATE community and asked for something addressed by its slug (its feed, or
 * creating a post in it). Rendered as a 403 ProblemDetail that carries the community's public info, so a client can show
 * "Request to join". Things addressed by a post or comment id answer 404 instead (they must not confirm the post exists).
 */
public class PrivateCommunityException extends RuntimeException {

    private final transient CommunityResponse community;

    public PrivateCommunityException(CommunityResponse community) {
        super("This community is private. Only its members can see or write posts here.");
        this.community = community;
    }

    public CommunityResponse community() {
        return community;
    }
}
