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

    /**
     * Public. {@code sort} is hot (default), new, top, rising or controversial; {@code t} (hour, day, week, month, year, all; default day)
     * is the window of top and controversial and is ignored by the others. Anything else is a 400.
     * Offset paging (plan ADR-4): under concurrent votes a row can repeat or be skipped between pages. */
    /** Needs a token. Posts from the communities the caller has joined; the public feed (personalised=false) when they have joined none. */
    @GetMapping("/api/feed/home")
    public HomeFeedResponse home(@AuthenticationPrincipal Jwt jwt,
                                 @RequestParam(defaultValue = "0") @Min(0) int page,
                                 @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size,
                                 @RequestParam(defaultValue = "hot") String sort,
                                 @RequestParam(name = "t", defaultValue = "day") String t) {
        return feed.home(CurrentUser.id(jwt), page, size, FeedSort.parse(sort), FeedPeriod.parse(t));
    }

    @GetMapping("/api/popular")
    public FeedResponse popular(@RequestParam(defaultValue = "0") @Min(0) int page,
                                @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size,
                                @RequestParam(defaultValue = "hot") String sort,
                                @RequestParam(name = "t", defaultValue = "day") String t) {
        return feed.popular(page, size, FeedSort.parse(sort), FeedPeriod.parse(t));
    }

    @GetMapping("/api/communities/{slug}/feed")
    public FeedResponse feed(@PathVariable String slug, @AuthenticationPrincipal Jwt jwt,
                             @RequestParam(defaultValue = "0") @Min(0) int page,
                             @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size,
                             @RequestParam(defaultValue = "hot") String sort,
                             @RequestParam(name = "t", defaultValue = "day") String t) {
        return feed.feed(slug, page, size, CurrentUser.idOrNull(jwt), FeedSort.parse(sort), FeedPeriod.parse(t));
    }
}
