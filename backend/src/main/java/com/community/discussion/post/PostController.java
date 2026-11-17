package com.community.discussion.post;

import com.community.discussion.auth.CurrentUser;
import com.community.discussion.comment.ThreadQuery;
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
    private final ThreadQuery thread;

    public PostController(PostService posts, ThreadQuery thread) {
        this.posts = posts;
        this.thread = thread;
    }

    @PostMapping("/api/communities/{slug}/posts")
    @ResponseStatus(HttpStatus.CREATED)
    public PostResponse create(@PathVariable String slug, @AuthenticationPrincipal Jwt jwt,
                               @Valid @RequestBody CreatePostRequest request) {
        return PostResponse.from(posts.create(slug, CurrentUser.id(jwt), request.title(), request.body()));
    }

    /** Public. Two queries in total: the post, then all of its comments and replies at once. */
    @GetMapping("/api/posts/{id}")
    public PostDetailResponse get(@PathVariable long id) {
        PostResponse post = PostResponse.from(posts.get(id));
        return new PostDetailResponse(post, thread.load(id));
    }
}
