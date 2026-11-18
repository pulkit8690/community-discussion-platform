package com.community.discussion.user;

import com.community.discussion.auth.CurrentUser;
import jakarta.validation.constraints.Min;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Public profile endpoints (anonymous callers allowed; the lists are filtered for the viewer when a token is present). 20 per page. */
@RestController
public class ProfileController {

    private static final int PAGE_SIZE = 20;

    private final ProfileService profiles;

    public ProfileController(ProfileService profiles) {
        this.profiles = profiles;
    }

    @GetMapping("/api/users/{username}")
    public ProfileService.Profile profile(@PathVariable String username) {
        return profiles.profile(username);
    }

    @GetMapping("/api/users/{username}/posts")
    public ProfileService.Page<ProfileService.UserPost> posts(@PathVariable String username, @AuthenticationPrincipal Jwt jwt,
                                                              @RequestParam(defaultValue = "0") @Min(0) int page) {
        return profiles.posts(username, CurrentUser.idOrNull(jwt), page, PAGE_SIZE);
    }

    @GetMapping("/api/users/{username}/comments")
    public ProfileService.Page<ProfileService.UserComment> comments(@PathVariable String username, @AuthenticationPrincipal Jwt jwt,
                                                                    @RequestParam(defaultValue = "0") @Min(0) int page) {
        return profiles.comments(username, CurrentUser.idOrNull(jwt), page, PAGE_SIZE);
    }
}
