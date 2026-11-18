package com.community.discussion.common;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** The new text of a post or comment (1 to 10,000 characters, not blank). Titles cannot be edited. */
public record EditBodyRequest(@NotBlank @Size(max = 10_000) String body) {
}
