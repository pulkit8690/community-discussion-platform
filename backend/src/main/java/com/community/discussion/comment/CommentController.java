package com.community.discussion.comment;

import com.community.discussion.auth.CurrentUser;
import com.community.discussion.user.UserDirectory;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import com.community.discussion.common.EditBodyRequest;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class CommentController {

    private final CommentService comments;
    private final UserDirectory users;

    public CommentController(CommentService comments, UserDirectory users) {
        this.comments = comments;
        this.users = users;
    }

    @PostMapping("/api/posts/{postId}/comments")
    @ResponseStatus(HttpStatus.CREATED)
    public CommentResponse comment(@PathVariable long postId, @AuthenticationPrincipal Jwt jwt,
                                   @Valid @RequestBody CreateCommentRequest request) {
        long userId = CurrentUser.id(jwt);
        return CommentResponse.from(comments.addComment(postId, userId, request.body()), users.usernameOf(userId));
    }

    @PostMapping("/api/comments/{commentId}/replies")
    @ResponseStatus(HttpStatus.CREATED)
    public CommentResponse reply(@PathVariable long commentId, @AuthenticationPrincipal Jwt jwt,
                                 @Valid @RequestBody CreateCommentRequest request) {
        long userId = CurrentUser.id(jwt);
        return CommentResponse.from(comments.addReply(commentId, userId, request.body()), users.usernameOf(userId));
    }

    /** Edit the text of your own comment or reply. Returns it with {@code editedAt}. */
    @PutMapping("/api/comments/{commentId}")
    public CommentResponse edit(@PathVariable long commentId, @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody EditBodyRequest request) {
        long userId = CurrentUser.id(jwt);
        return comments.edit(commentId, userId, request.body(), users.usernameOf(userId));
    }

    /** Author only. 204 whether the comment was just deleted or already was; 403 for someone else's; 404 if unknown. */
    @DeleteMapping("/api/comments/{commentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long commentId, @AuthenticationPrincipal Jwt jwt) {
        comments.delete(commentId, CurrentUser.id(jwt));
    }
}
