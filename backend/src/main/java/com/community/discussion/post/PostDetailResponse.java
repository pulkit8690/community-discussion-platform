package com.community.discussion.post;

import com.community.discussion.comment.ThreadComment;

import java.util.List;

/**
 * A post page: the post and its comments (at most {@code ThreadQuery.MAX_TOP_LEVEL_COMMENTS} top-level ones,
 * best first, each with its replies oldest first).
 */
public record PostDetailResponse(PostResponse post, List<ThreadComment> comments) {
}
