package com.community.discussion.moderation;

import com.community.discussion.comment.Comment;
import com.community.discussion.comment.CommentRepository;
import com.community.discussion.common.ForbiddenException;
import com.community.discussion.common.ResourceNotFoundException;
import com.community.discussion.community.Community;
import com.community.discussion.community.CommunityAccess;
import com.community.discussion.community.CommunityMembers;
import com.community.discussion.community.CommunityRepository;
import com.community.discussion.community.Membership;
import com.community.discussion.outbox.OutboxWriter;
import com.community.discussion.post.Post;
import com.community.discussion.post.PostRemoved;
import com.community.discussion.post.PostRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * Moderator removal: the OWNER or an ADMIN of a community removes a post or comment. The item keeps its row, its votes and its
 * place in the thread (like a deleted one) but is shown as removed: its body is blanked in the same statement, and the response
 * carries {@code removed: true} with no text and no author. Removing a POST also writes a post.deleted outbox row in the same
 * transaction (the search index forgets it) and evicts the cached feed page after the commit. Removing twice is a no-op.
 *
 * <p>Answers: unknown, or in a deleted community, or in a private community the caller may not read: 404; a reader who is not an
 * owner or admin: 403. A comment removal needs no outbox row (comments are not indexed).
 */
@Service
public class ModerationService {

    private final PostRepository posts;
    private final CommentRepository comments;
    private final CommunityRepository communities;
    private final CommunityMembers members;
    private final CommunityAccess access;
    private final OutboxWriter outbox;
    private final ApplicationEventPublisher events;
    private final JdbcClient jdbc;
    private final Clock clock;

    public ModerationService(PostRepository posts, CommentRepository comments, CommunityRepository communities,
                             CommunityMembers members, CommunityAccess access, OutboxWriter outbox,
                             ApplicationEventPublisher events, JdbcClient jdbc, Clock clock) {
        this.posts = posts;
        this.comments = comments;
        this.communities = communities;
        this.members = members;
        this.access = access;
        this.outbox = outbox;
        this.events = events;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional
    public void removePost(long postId, long actorId) {
        Post post = posts.findById(postId).orElseThrow(() -> new ResourceNotFoundException("Post not found."));
        Community community = requireModerator(post.getCommunityId(), actorId, "Post not found.");
        if (post.isDeleted() || post.isRemoved()) {
            return; // already hidden: nothing to do
        }
        Instant now = clock.instant();
        int changed = jdbc.sql("UPDATE posts SET removed_at = :now, removed_by = :actor, body = '' WHERE id = :id AND removed_at IS NULL AND deleted_at IS NULL")
                .param("now", LocalDateTime.ofInstant(now, ZoneOffset.UTC)).param("actor", actorId).param("id", postId).update();
        if (changed == 1) {
            outbox.recordPostDeleted(postId, now);
            events.publishEvent(new PostRemoved(postId, community.getId()));
        }
    }

    @Transactional
    public void removeComment(long commentId, long actorId) {
        Comment comment = comments.findById(commentId).orElseThrow(() -> new ResourceNotFoundException("Comment not found."));
        Post post = posts.findById(comment.getPostId()).orElseThrow(() -> new ResourceNotFoundException("Comment not found."));
        requireModerator(post.getCommunityId(), actorId, "Comment not found.");
        if (comment.isDeleted() || comment.isRemoved()) {
            return;
        }
        jdbc.sql("UPDATE comments SET removed_at = :now, removed_by = :actor, body = '' WHERE id = :id AND removed_at IS NULL AND deleted_at IS NULL")
                .param("now", LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)).param("actor", actorId).param("id", commentId).update();
    }

    /** The community must exist and be readable by the actor (else 404, as for any id-addressed thing); then the actor must lead it (else 403). */
    private Community requireModerator(long communityId, long actorId, String notFound) {
        Community community = communities.findById(communityId).orElseThrow(() -> new ResourceNotFoundException(notFound));
        if (community.isDeleted()) {
            throw new ResourceNotFoundException(notFound);
        }
        access.requireReadOrNotFound(community, actorId, notFound);
        if (!members.find(communityId, actorId).filter(Membership::isLeader).isPresent()) {
            throw new ForbiddenException("Only the owner or an admin of this community can remove content.");
        }
        return community;
    }
}
