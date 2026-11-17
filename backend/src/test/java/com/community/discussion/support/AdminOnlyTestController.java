package com.community.discussion.support;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Test-only. Nobody has the ADMIN authority, so this proves method security is on and that an
 * authenticated-but-not-allowed request gets a 403 ProblemDetail (the URL rules alone only say "authenticated").
 */
@RestController
class AdminOnlyTestController {

    @GetMapping("/api/test/admin")
    @PreAuthorize("hasAuthority('ADMIN')")
    String admin() {
        return "secret";
    }
}
