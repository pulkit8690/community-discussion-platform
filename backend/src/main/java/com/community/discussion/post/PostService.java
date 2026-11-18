package com.community.discussion.post;

import com.community.discussion.common.ConflictException;
import com.community.discussion.common.ForbiddenException;
import com.community.discussion.common.ResourceNotFoundException;
import com.community.discussion.community.Community;
import com.community.discussion.community.CommunityAccess;
import com.community.discussion.community.CommunityRepository;
import com.community.discussion.outbox.OutboxWriter;
import com.community.discussion.outbox.PostCreatedPayload;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

@Service
public class PostService {

    private final PostRepository posts;
    private final CommunityRepository communities;
    private final CommunityAccess access;
    private final OutboxWriter outbox;
    private final ApplicationEventPublisher events;
    private final JdbcClient jdbc;
    private final Clock clock;

    public PostService(PostRepository posts, CommunityRepository communities, CommunityAccess access, OutboxWriter outbox,
                       ApplicationEventPublisher events, JdbcClient jdbc, Clock clock) {
        this.posts = posts;
        this.communities = communities;
        this.access = access;
        this.outbox = outbox;
        this.events = events;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * The post and its outbox row are written in this one transaction: both commit or neither does, so a post
     * can never exist without the event that will index it (and an event never exists for a rolled-back post).
     * The author is the caller's id from the token. created_at comes from the app's UTC millisecond clock.
     * A deleted community is as good as missing: 404.
     */
    @Transactional
    public Post create(String communitySlug, long authorId, String title, String body) {
        Community community = communities.findBySlug(communitySlug)
                .filter(c -> !c.isDeleted())
                .orElseThrow(() -> new ResourceNotFoundException("Community not found."));
        access.requireReadOrPrivate(community, authorId); // a private community takes posts from its active members only (403 with its public info)
        Instant now = clock.instant();

        Post post = posts.saveAndFlush(new Post(community.getId(), authorId, title, body, now));
        outbox.recordPostCreated(
                new PostCreatedPayload(post.getId(), community.getId(), title, body, now), now);

        events.publishEvent(new PostCreated(post.getId(), community.getId()));
        return post;
    }

    /**
     * Edit the BODY (a title is immutable, like Reddit), by the author only, in ONE transaction: the new text, edited_at and a
     * post.updated outbox row (so the search index re-embeds it) are written together or not at all, and the cached feed page is
     * evicted after the commit. Not allowed on a deleted or removed post (409). Saving the same text again changes nothing.
     * Order of the answers: unknown post, deleted community, or a private community you may not read: 404; someone else's post: 403.
     */
    @Transactional
    public PostResponse edit(long postId, long userId, String body, String authorName) {
        Post post = posts.findById(postId).orElseThrow(() -> new ResourceNotFoundException("Post not found."));
        Community community = communities.findById(post.getCommunityId()).orElseThrow();
        if (community.isDeleted()) {
            throw new ResourceNotFoundException("Post not found.");
        }
        access.requireReadOrNotFound(community, userId, "Post not found.");
        if (!post.getAuthorId().equals(userId)) {
            throw new ForbiddenException("Only the author can edit this post.");
        }
        if (post.isDeleted() || post.isRemoved()) {
            throw new ConflictException("Post unavailable", "A deleted or removed post cannot be edited.");
        }
        if (post.getBody().equals(body)) {
            return PostResponse.of(post.getId(), community.getId(), userId, authorName, post.getTitle(), body, post.getScore(),
                    post.getCreatedAt(), false, false, post.getEditedAt());
        }
        Instant now = clock.instant();
        int changed = jdbc.sql("UPDATE posts SET body = :body, edited_at = :now WHERE id = :id AND deleted_at IS NULL AND removed_at IS NULL")
                .param("body", body).param("now", LocalDateTime.ofInstant(now, ZoneOffset.UTC)).param("id", postId).update();
        if (changed == 0) {
            throw new ConflictException("Post unavailable", "A deleted or removed post cannot be edited."); // it was deleted meanwhile
        }
        outbox.recordPostUpdated(new PostCreatedPayload(postId, community.getId(), post.getTitle(), body, post.getCreatedAt()), now);
        events.publishEvent(new PostUpdated(postId, community.getId()));
        return PostResponse.of(post.getId(), community.getId(), userId, authorName, post.getTitle(), body, post.getScore(),
                post.getCreatedAt(), false, false, now);
    }

    /**
     * Soft delete, by the author only. In ONE transaction: mark the row deleted and blank its body, and write the
     * post.deleted outbox row (so the search index forgets the post); both commit or neither does. The feed key is
     * evicted after the commit. Deleting again is a no-op (the controller answers 204 both times).
     *
     * <p>Order of the answers: no such post, or its community was deleted: 404; somebody else's post: 403.
     * The row stays: its comments, votes and the thread URL keep working, with the body and author hidden.
     */
    @Transactional
    public void delete(long postId, long userId) {
        Post post = posts.findById(postId).orElseThrow(() -> new ResourceNotFoundException("Post not found."));
        Community community = communities.findById(post.getCommunityId()).orElseThrow();
        if (community.isDeleted()) {
            throw new ResourceNotFoundException("Post not found.");
        }
        access.requireReadOrNotFound(community, userId, "Post not found."); // removed from a private community: its posts are gone for you too
        if (!post.getAuthorId().equals(userId)) {
            throw new ForbiddenException("Only the author can delete this post.");
        }
        if (post.isDeleted()) {
            return;
        }
        Instant now = clock.instant();
        int changed = jdbc.sql("UPDATE posts SET deleted_at = :now, body = '' WHERE id = :id AND deleted_at IS NULL")
                .param("now", LocalDateTime.ofInstant(now, ZoneOffset.UTC)).param("id", postId).update();
        if (changed == 0) {
            return; // a concurrent delete of the same post won
        }
        outbox.recordPostDeleted(postId, now);
        events.publishEvent(new PostDeleted(postId, community.getId()));
    }
}
