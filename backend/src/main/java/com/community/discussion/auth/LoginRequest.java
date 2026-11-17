package com.community.discussion.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;

/**
 * No minimum length on login (a wrong short password is just a failed login). The 72-byte cap
 * stays: it depends only on the request, not on whether the account exists, so it leaks nothing.
 */
public record LoginRequest(
        @NotBlank String email,
        @NotEmpty @MaxUtf8Bytes(value = 72, message = "must be at most 72 bytes when UTF-8 encoded") String password) {

    public LoginRequest {
        email = Emails.normalize(email);
    }
}
