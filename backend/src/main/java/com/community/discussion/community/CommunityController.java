package com.community.discussion.community;

import com.community.discussion.auth.CurrentUser;
import com.community.discussion.common.ResourceNotFoundException;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/communities")
public class CommunityController {

    private final CommunityRepository communities;
    private final CommunityService service;
    private final CommunityViews views;

    public CommunityController(CommunityRepository communities, CommunityService service, CommunityViews views) {
        this.communities = communities;
        this.service = service;
        this.views = views;
    }

    /** Public: every community that has not been deleted (seeded and user-created), by name. No paging yet. */
    @GetMapping
    public List<CommunityResponse> list(@AuthenticationPrincipal Jwt jwt) {
        return views.list(communities.findAllByDeletedAtIsNullOrderByNameAsc(), CurrentUser.idOrNull(jwt));
    }

    /** Public: one community by slug. Unknown or deleted is a 404. */
    @GetMapping("/{slug}")
    public CommunityResponse get(@PathVariable String slug, @AuthenticationPrincipal Jwt jwt) {
        Community community = communities.findBySlug(slug).filter(c -> !c.isDeleted())
                .orElseThrow(() -> new ResourceNotFoundException("Community not found."));
        return views.one(community, CurrentUser.idOrNull(jwt)); // public info for everyone, also for a private community
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CommunityResponse create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreateCommunityRequest request) {
        long userId = CurrentUser.id(jwt);
        Community created = service.create(request.slug(), request.name(), request.description(), request.visibility(), userId);
        return views.one(created, userId);
    }

    /** Owner only; 204. The community, its feed and its posts' threads then answer 404 and it leaves the list. */
    @DeleteMapping("/{slug}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String slug, @AuthenticationPrincipal Jwt jwt) {
        service.delete(slug, CurrentUser.id(jwt));
    }
}
