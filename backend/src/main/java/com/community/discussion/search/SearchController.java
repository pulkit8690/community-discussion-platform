package com.community.discussion.search;

import com.community.discussion.auth.CurrentUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;

import com.community.discussion.common.BadInputException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/search")
public class SearchController {

    public static final int MIN_QUERY = 2;
    public static final int MAX_QUERY = 200;

    private final SearchService service;

    public SearchController(SearchService service) {
        this.service = service;
    }

    /** Public. {@code q} is required, 2 to 200 characters after trimming. */
    @GetMapping
    public SearchResponse search(@RequestParam(name = "q", required = false) String q, @AuthenticationPrincipal Jwt jwt) {
        String query = q == null ? "" : q.strip();
        if (query.length() < MIN_QUERY || query.length() > MAX_QUERY) {
            throw new BadInputException("q", "must be " + MIN_QUERY + " to " + MAX_QUERY + " characters");
        }
        return service.search(query, CurrentUser.idOrNull(jwt)); // private communities only show up for their active members
    }
}
