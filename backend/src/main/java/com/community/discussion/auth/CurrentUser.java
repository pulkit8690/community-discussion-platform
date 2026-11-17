package com.community.discussion.auth;

import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.oauth2.jwt.Jwt;

/** The authenticated user's id is the JWT subject, and nothing a request body says can override it. */
public final class CurrentUser {

    private CurrentUser() {
    }

    /** The caller's id, or null for an anonymous request on a public route. */
    public static Long idOrNull(Jwt jwt) {
        return jwt == null ? null : id(jwt);
    }

    public static long id(Jwt jwt) {
        try {
            return Long.parseLong(jwt.getSubject());
        } catch (NumberFormatException e) {
            throw new BadCredentialsException("Malformed subject");
        }
    }
}
