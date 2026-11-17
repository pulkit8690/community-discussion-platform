package com.community.discussion.indexing;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * A post's Qdrant point id is a UUID derived from the post id, so indexing the same post twice (a redelivered
 * event, or a reindex) is an upsert of the same point and never a duplicate. The database auto-increment value is
 * not used as an id directly because a Qdrant point id must be a UUID or an unsigned integer and the "post:" prefix
 * keeps room for other kinds of points later.
 */
public final class PointIds {

    private PointIds() {
    }

    public static UUID forPost(long postId) {
        return UUID.nameUUIDFromBytes(("post:" + postId).getBytes(StandardCharsets.UTF_8));
    }
}
