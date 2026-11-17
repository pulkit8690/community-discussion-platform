package com.community.discussion.comment;

import com.community.discussion.common.ResourceNotFoundException;
import com.community.discussion.post.PostRepository;
import org.springframework.stereotype.Service;

import java.time.Clock;

@Service
public class CommentService {

    private final CommentRepository comments;
    private final PostRepository posts;
    private final Clock clock;

    public CommentService(CommentRepository comments, PostRepository posts, Clock clock) {
        this.comments = comments;
        this.posts = posts;
        this.clock = clock;
    }

    /** A top-level comment: parent_id stays NULL. */
    public Comment addComment(long postId, long authorId, String body) {
        if (!posts.existsById(postId)) {
            throw new ResourceNotFoundException("Post not found.");
        }
        return comments.saveAndFlush(new Comment(postId, null, authorId, body, clock.instant()));
    }

    /**
     * A reply: the parent must exist and must itself be top-level (the depth cap, which MySQL cannot express
     * without a trigger). post_id is copied from the parent, never taken from the client. A parent's own
     * parent_id never changes, so checking it here cannot race. The composite FK from V5 stays as the backstop
     * for "same post as the parent".
     */
    public Comment addReply(long parentId, long authorId, String body) {
        Comment parent = comments.findById(parentId)
                .orElseThrow(() -> new ResourceNotFoundException("Comment not found."));
        if (parent.getParentId() != null) {
            throw new ReplyNestingException();
        }
        return comments.saveAndFlush(new Comment(parent.getPostId(), parent.getId(), authorId, body, clock.instant()));
    }
}
