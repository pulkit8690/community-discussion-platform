package com.community.discussion.moderation;

import com.community.discussion.auth.CurrentUser;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Owner and admins only (see ModerationService). 204, and 204 again if the item was already removed. */
@RestController
public class ModerationController {

    private final ModerationService moderation;

    public ModerationController(ModerationService moderation) {
        this.moderation = moderation;
    }

    @PostMapping("/api/posts/{id}/remove")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removePost(@PathVariable long id, @AuthenticationPrincipal Jwt jwt) {
        moderation.removePost(id, CurrentUser.id(jwt));
    }

    @PostMapping("/api/comments/{id}/remove")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeComment(@PathVariable long id, @AuthenticationPrincipal Jwt jwt) {
        moderation.removeComment(id, CurrentUser.id(jwt));
    }
}
