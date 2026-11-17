package com.community.discussion.comment;

import com.community.discussion.auth.CurrentUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class CommentController {

    private final CommentService comments;

    public CommentController(CommentService comments) {
        this.comments = comments;
    }

    @PostMapping("/api/posts/{postId}/comments")
    @ResponseStatus(HttpStatus.CREATED)
    public CommentResponse comment(@PathVariable long postId, @AuthenticationPrincipal Jwt jwt,
                                   @Valid @RequestBody CreateCommentRequest request) {
        return CommentResponse.from(comments.addComment(postId, CurrentUser.id(jwt), request.body()));
    }

    @PostMapping("/api/comments/{commentId}/replies")
    @ResponseStatus(HttpStatus.CREATED)
    public CommentResponse reply(@PathVariable long commentId, @AuthenticationPrincipal Jwt jwt,
                                 @Valid @RequestBody CreateCommentRequest request) {
        return CommentResponse.from(comments.addReply(commentId, CurrentUser.id(jwt), request.body()));
    }
}
