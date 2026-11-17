package com.community.discussion.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * The email is normalized in the constructor, so validation, storage and lookup all see the same value.
 * The password is never trimmed or changed. The username is taken exactly as typed (a leading or trailing space makes
 * it invalid rather than being silently trimmed); its case is kept for display and ignored for uniqueness.
 */
public record RegisterRequest(
        @NotBlank
        @Size(max = 255)
        // Hibernate Validator's default @Email accepts "a@b"; the regexp also requires a dot in the domain.
        @Email(regexp = "^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")
        String email,
        @NotBlank
        @Pattern(regexp = "^[A-Za-z0-9_-]{3,20}$",
                message = "must be 3 to 20 characters: letters, digits, underscore or hyphen")
        String username,
        @NotNull
        @Size(min = 8, message = "must be at least 8 characters")
        @MaxUtf8Bytes(value = 72, message = "must be at most 72 bytes when UTF-8 encoded (BCrypt limit)")
        String password) {

    public RegisterRequest {
        email = Emails.normalize(email);
    }
}
