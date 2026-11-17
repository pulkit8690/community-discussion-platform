package com.community.discussion.community;

import com.community.discussion.auth.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Membership endpoints. All of them need a token; who may call which one is decided in {@link MembershipService}. */
@RestController
@RequestMapping("/api/communities/{slug}")
public class MembershipController {

    public record DecisionRequest(@NotNull MembershipService.Decision decision) {
    }

    public record RoleRequest(@NotNull MemberRole role) {
    }

    private final MembershipService service;

    public MembershipController(MembershipService service) {
        this.service = service;
    }

    /** Join (PUBLIC: active at once, PRIVATE: a pending request). Idempotent. Returns the caller's membership. */
    @PutMapping("/membership")
    public Membership join(@PathVariable String slug, @AuthenticationPrincipal Jwt jwt) {
        return service.join(slug, CurrentUser.id(jwt));
    }

    /** Leave, or cancel a pending request. The owner cannot (409). */
    @DeleteMapping("/membership")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void leave(@PathVariable String slug, @AuthenticationPrincipal Jwt jwt) {
        service.leave(slug, CurrentUser.id(jwt));
    }

    @GetMapping("/join-requests")
    public List<MembershipService.JoinRequestView> joinRequests(@PathVariable String slug, @AuthenticationPrincipal Jwt jwt) {
        return service.joinRequests(slug, CurrentUser.id(jwt));
    }

    @PutMapping("/join-requests/{username}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void decide(@PathVariable String slug, @PathVariable String username, @Valid @RequestBody DecisionRequest request,
                       @AuthenticationPrincipal Jwt jwt) {
        service.decide(slug, username, request.decision(), CurrentUser.id(jwt));
    }

    @GetMapping("/members")
    public List<MembershipService.MemberView> members(@PathVariable String slug, @AuthenticationPrincipal Jwt jwt) {
        return service.members(slug, CurrentUser.id(jwt));
    }

    @DeleteMapping("/members/{username}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable String slug, @PathVariable String username, @AuthenticationPrincipal Jwt jwt) {
        service.removeMember(slug, username, CurrentUser.id(jwt));
    }

    @PutMapping("/members/{username}/role")
    public MembershipService.MemberView changeRole(@PathVariable String slug, @PathVariable String username,
                                                   @Valid @RequestBody RoleRequest request, @AuthenticationPrincipal Jwt jwt) {
        return service.changeRole(slug, username, request.role(), CurrentUser.id(jwt));
    }
}
