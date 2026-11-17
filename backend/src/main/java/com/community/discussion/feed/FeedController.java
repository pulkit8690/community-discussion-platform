package com.community.discussion.feed;

import com.community.discussion.auth.CurrentUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class FeedController {

    private final FeedService feed;

    public FeedController(FeedService feed) {
        this.feed = feed;
    }

    /** Public. Offset paging (plan ADR-4): under concurrent votes a row can repeat or be skipped between pages. */
    @GetMapping("/api/communities/{slug}/feed")
    public FeedResponse feed(@PathVariable String slug, @AuthenticationPrincipal Jwt jwt,
                             @RequestParam(defaultValue = "0") @Min(0) int page,
                             @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size) {
        return feed.feed(slug, page, size, CurrentUser.idOrNull(jwt));
    }
}
