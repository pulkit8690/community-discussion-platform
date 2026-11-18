package com.community.discussion.comment;

import com.community.discussion.common.ConflictException;
import com.community.discussion.common.ForbiddenException;
import com.community.discussion.common.ResourceNotFoundException;
import com.community.discussion.community.Community;
import com.community.discussion.community.CommunityAccess;
import com.community.discussion.community.CommunityRepository;
import com.community.discussion.post.Post;
import com.community.discussion.post.PostRepository;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

@Service
public class CommentService {

    private final CommentRepository comments;
    private final PostRepository posts;
    private final CommunityRepository communities;
    private final CommunityAccess access;
    private final JdbcClient jdbc;
    private final Clock clock;

    public CommentService(CommentRepository comments, PostRepository posts, CommunityRepository communities, CommunityAccess access,
                          JdbcClient jdbc, Clock clock) {
        this.comments = comments;
        this.posts = posts;
        this.communities = communities;
        this.access = access;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * A top-level comment: parent_id stays NULL. 404 for no such post or a deleted community; 409 for a deleted post
     * (its thread is still readable, but it takes no new comments).
     */
    public Comment addComment(long postId, long authorId, String body) {
        Post post = posts.findById(postId).orElseThrow(() -> new ResourceNotFoundException("Post not found."));
        requireOpenPost(post, authorId);
        return comments.saveAndFlush(new Comment(postId, null, authorId, body, clock.instant()));
    }

    /**
     * A reply: the parent must exist and must itself be top-level (the depth cap, which MySQL cannot express
     * without a trigger). post_id is copied from the parent, never taken from the client. A parent's own
     * parent_id never changes, so checking it here cannot race. The composite FK from V5 stays as the backstop
     * for "same post as the parent". 409 if the post or the parent comment is deleted.
     */
    public Comment addReply(long parentId, long authorId, String body) {
        Comment parent = comments.findById(parentId)
                .orElseThrow(() -> new ResourceNotFoundException("Comment not found."));
        Post post = posts.findById(parent.getPostId()).orElseThrow(() -> new ResourceNotFoundException("Comment not found."));
        requireOpenPost(post, authorId);
        if (parent.isDeleted() || parent.isRemoved()) {
            throw new ConflictException("Comment deleted", "This comment has been deleted or removed; it can no longer be replied to.");
        }
        if (parent.getParentId() != null) {
            throw new ReplyNestingException();
        }
        return comments.saveAndFlush(new Comment(parent.getPostId(), parent.getId(), authorId, body, clock.instant()));
    }

    /**
     * Edit the text of your own comment or reply. Not allowed on a deleted or removed comment, or under a deleted or removed
     * post (409). Same 404 rules as everything addressed by an id; someone else's comment is a 403.
     */
    @Transactional
    public CommentResponse edit(long commentId, long userId, String body, String authorName) {
        Comment comment = comments.findById(commentId).orElseThrow(() -> new ResourceNotFoundException("Comment not found."));
        Post post = posts.findById(comment.getPostId()).orElseThrow(() -> new ResourceNotFoundException("Comment not found."));
        Community community = communities.findById(post.getCommunityId()).orElseThrow();
        if (community.isDeleted()) {
            throw new ResourceNotFoundException("Comment not found.");
        }
        access.requireReadOrNotFound(community, userId, "Comment not found.");
        if (!comment.getAuthorId().equals(userId)) {
            throw new ForbiddenException("Only the author can edit this comment.");
        }
        if (comment.isDeleted() || comment.isRemoved() || post.isDeleted() || post.isRemoved()) {
            throw new ConflictException("Comment unavailable", "A deleted or removed comment cannot be edited.");
        }
        if (comment.getBody().equals(body)) {
            return CommentResponse.of(comment.getId(), comment.getPostId(), comment.getParentId(), userId, authorName, body,
                    comment.getScore(), comment.getCreatedAt(), false, false, comment.getEditedAt());
        }
        Instant now = clock.instant();
        int changed = jdbc.sql("UPDATE comments SET body = :body, edited_at = :now WHERE id = :id AND deleted_at IS NULL AND removed_at IS NULL")
                .param("body", body).param("now", LocalDateTime.ofInstant(now, ZoneOffset.UTC)).param("id", commentId).update();
        if (changed == 0) {
            throw new ConflictException("Comment unavailable", "A deleted or removed comment cannot be edited.");
        }
        return CommentResponse.of(comment.getId(), comment.getPostId(), comment.getParentId(), userId, authorName, body,
                comment.getScore(), comment.getCreatedAt(), false, false, now);
    }

    /**
     * Soft delete by the author only. The comment STAYS in the tree (its replies stay readable) with its body
     * blanked; the thread shows it as deleted with no body and no author. Deleting again is a no-op.
     * 404 for no such comment or a deleted community, 403 for someone else's comment.
     */
    @Transactional
    public void delete(long commentId, long userId) {
        Comment comment = comments.findById(commentId)
                .orElseThrow(() -> new ResourceNotFoundException("Comment not found."));
        Post post = posts.findById(comment.getPostId()).orElseThrow(() -> new ResourceNotFoundException("Comment not found."));
        Community community = communities.findById(post.getCommunityId()).orElseThrow();
        if (community.isDeleted()) {
            throw new ResourceNotFoundException("Comment not found.");
        }
        access.requireReadOrNotFound(community, userId, "Comment not found.");
        if (!comment.getAuthorId().equals(userId)) {
            throw new ForbiddenException("Only the author can delete this comment.");
        }
        if (comment.isDeleted()) {
            return;
        }
        jdbc.sql("UPDATE comments SET deleted_at = :now, body = '' WHERE id = :id AND deleted_at IS NULL")
                .param("now", LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)).param("id", commentId).update();
    }

    private void requireOpenPost(Post post, long userId) {
        Community community = communities.findById(post.getCommunityId()).orElseThrow();
        if (community.isDeleted()) {
            throw new ResourceNotFoundException("Post not found.");
        }
        access.requireReadOrNotFound(community, userId, "Post not found."); // a private post is invisible to non-members: 404, not 403
        if (post.isDeleted() || post.isRemoved()) {
            throw new ConflictException("Post deleted", "This post has been deleted or removed; it can no longer be commented on.");
        }
    }
}
