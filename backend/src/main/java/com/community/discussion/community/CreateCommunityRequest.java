package com.community.discussion.community;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** The owner is the caller (the JWT subject); there is no owner field. */
public record CreateCommunityRequest(
        @NotBlank
        @Pattern(regexp = "^[a-z0-9_]{3,21}$", message = "must be 3 to 21 characters: lowercase letters, digits or underscore")
        String slug,
        @NotBlank @Size(max = 50) String name,
        @Size(max = 500) String description,
        /** PUBLIC (the default when omitted) or PRIVATE. Fixed for the life of the community. */
        Visibility visibility) {
}
