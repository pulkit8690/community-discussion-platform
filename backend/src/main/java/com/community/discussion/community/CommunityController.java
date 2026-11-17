package com.community.discussion.community;

import com.community.discussion.auth.CurrentUser;
import com.community.discussion.common.ResourceNotFoundException;
import com.community.discussion.user.UserDirectory;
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
import java.util.Map;
import java.util.Objects;

@RestController
@RequestMapping("/api/communities")
public class CommunityController {

    private final CommunityRepository communities;
    private final CommunityService service;
    private final UserDirectory users;

    public CommunityController(CommunityRepository communities, CommunityService service, UserDirectory users) {
        this.communities = communities;
        this.service = service;
        this.users = users;
    }

    /** Public: every community that has not been deleted (seeded and user-created), by name. No paging yet. */
    @GetMapping
    public List<CommunityResponse> list() {
        List<Community> all = communities.findAllByDeletedAtIsNullOrderByNameAsc();
        Map<Long, String> owners = users.usernamesOf(all.stream().map(Community::getOwnerId)
                .filter(Objects::nonNull).distinct().toList());
        return all.stream().map(c -> CommunityResponse.from(c, owners.get(c.getOwnerId()))).toList();
    }

    /** Public: one community by slug. Unknown or deleted is a 404. */
    @GetMapping("/{slug}")
    public CommunityResponse get(@PathVariable String slug) {
        Community community = communities.findBySlug(slug).filter(c -> !c.isDeleted())
                .orElseThrow(() -> new ResourceNotFoundException("Community not found."));
        return CommunityResponse.from(community, community.getOwnerId() == null ? null : users.usernameOf(community.getOwnerId()));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CommunityResponse create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreateCommunityRequest request) {
        long userId = CurrentUser.id(jwt);
        Community created = service.create(request.slug(), request.name(), request.description(), userId);
        return CommunityResponse.from(created, users.usernameOf(userId));
    }

    /** Owner only; 204. The community, its feed and its posts' threads then answer 404 and it leaves the list. */
    @DeleteMapping("/{slug}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String slug, @AuthenticationPrincipal Jwt jwt) {
        service.delete(slug, CurrentUser.id(jwt));
    }
}
