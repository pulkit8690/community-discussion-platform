package com.community.discussion.post;

import com.community.discussion.auth.CurrentUser;
import com.community.discussion.user.UserDirectory;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import com.community.discussion.common.EditBodyRequest;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PostController {

    private final PostService posts;
    private final PostThreadService threads;
    private final UserDirectory users;

    public PostController(PostService posts, PostThreadService threads, UserDirectory users) {
        this.posts = posts;
        this.threads = threads;
        this.users = users;
    }

    @PostMapping("/api/communities/{slug}/posts")
    @ResponseStatus(HttpStatus.CREATED)
    public PostResponse create(@PathVariable String slug, @AuthenticationPrincipal Jwt jwt,
                               @Valid @RequestBody CreatePostRequest request) {
        long userId = CurrentUser.id(jwt);
        return PostResponse.from(posts.create(slug, userId, request.title(), request.body()), users.usernameOf(userId));
    }

    /** Edit the body of your own post (the title is immutable). Returns the post with {@code editedAt}. */
    @PutMapping("/api/posts/{id}")
    public PostResponse edit(@PathVariable long id, @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody EditBodyRequest request) {
        long userId = CurrentUser.id(jwt);
        return posts.edit(id, userId, request.body(), users.usernameOf(userId));
    }

    /**
     * Public. Anonymous: 2 queries (the post, then all comments and replies). With a valid bearer token: one more
     * query for the caller's votes, and {@code myVote} on the post and every comment and reply. An invalid or
     * expired token is still a 401 here, as on every route: Spring authenticates a bearer token whenever one is sent.
     */
    @GetMapping("/api/posts/{id}")
    public PostDetailResponse get(@PathVariable long id, @AuthenticationPrincipal Jwt jwt,
                                  @org.springframework.web.bind.annotation.RequestParam(name = "commentSort", defaultValue = "best") String commentSort) {
        return threads.get(id, jwt == null ? null : CurrentUser.id(jwt), com.community.discussion.comment.CommentSort.parse(commentSort));
    }

    /** Author only. 204 whether the post was just deleted or already was (idempotent); 403 for someone else's post; 404 if unknown. */
    @DeleteMapping("/api/posts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id, @AuthenticationPrincipal Jwt jwt) {
        posts.delete(id, CurrentUser.id(jwt));
    }
}
