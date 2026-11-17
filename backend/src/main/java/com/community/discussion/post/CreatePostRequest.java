package com.community.discussion.post;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** There is deliberately no author field: the author is the JWT subject. Unknown JSON properties are ignored. */
public record CreatePostRequest(
        @NotBlank @Size(max = 300) String title,
        @NotBlank @Size(max = 10_000) String body) {
}
