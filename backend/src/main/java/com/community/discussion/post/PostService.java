package com.community.discussion.post;

import com.community.discussion.community.Community;
import com.community.discussion.community.CommunityRepository;
import com.community.discussion.common.ResourceNotFoundException;
import com.community.discussion.outbox.OutboxWriter;
import com.community.discussion.outbox.PostCreatedPayload;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;

@Service
public class PostService {

    private final PostRepository posts;
    private final CommunityRepository communities;
    private final OutboxWriter outbox;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public PostService(PostRepository posts, CommunityRepository communities, OutboxWriter outbox,
                       ApplicationEventPublisher events, Clock clock) {
        this.posts = posts;
        this.communities = communities;
        this.outbox = outbox;
        this.events = events;
        this.clock = clock;
    }

    /**
     * The post and its outbox row are written in this one transaction: both commit or neither does, so a post
     * can never exist without the event that will index it (and an event never exists for a rolled-back post).
     * The author is the caller's id from the token. created_at comes from the app's UTC millisecond clock.
     */
    @Transactional
    public Post create(String communitySlug, long authorId, String title, String body) {
        Community community = communities.findBySlug(communitySlug)
                .orElseThrow(() -> new ResourceNotFoundException("Community not found."));
        Instant now = clock.instant();

        Post post = posts.saveAndFlush(new Post(community.getId(), authorId, title, body, now));
        outbox.recordPostCreated(
                new PostCreatedPayload(post.getId(), community.getId(), title, body, now), now);

        events.publishEvent(new PostCreated(post.getId(), community.getId()));
        return post;
    }

    @Transactional(readOnly = true)
    public Post get(long id) {
        return posts.findById(id).orElseThrow(() -> new ResourceNotFoundException("Post not found."));
    }
}
