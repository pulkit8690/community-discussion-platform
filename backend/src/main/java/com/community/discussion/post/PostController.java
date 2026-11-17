package com.community.discussion.post;

import com.community.discussion.auth.CurrentUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PostController {

    private final PostService posts;
    private final PostThreadService threads;

    public PostController(PostService posts, PostThreadService threads) {
        this.posts = posts;
        this.threads = threads;
    }

    @PostMapping("/api/communities/{slug}/posts")
    @ResponseStatus(HttpStatus.CREATED)
    public PostResponse create(@PathVariable String slug, @AuthenticationPrincipal Jwt jwt,
                               @Valid @RequestBody CreatePostRequest request) {
        return PostResponse.from(posts.create(slug, CurrentUser.id(jwt), request.title(), request.body()));
    }

    /**
     * Public. Anonymous: 2 queries (the post, then all comments and replies). With a valid bearer token: one more
     * query for the caller's votes, and {@code myVote} on the post and every comment and reply. An invalid or
     * expired token is still a 401 here, as on every route: Spring authenticates a bearer token whenever one is sent.
     */
    @GetMapping("/api/posts/{id}")
    public PostDetailResponse get(@PathVariable long id, @AuthenticationPrincipal Jwt jwt) {
        return threads.get(id, jwt == null ? null : CurrentUser.id(jwt));
    }
}
