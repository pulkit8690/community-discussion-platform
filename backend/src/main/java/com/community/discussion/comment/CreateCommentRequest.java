package com.community.discussion.comment;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Used for both comments and replies. No author, post or parent field: those come from the token and the URL. */
public record CreateCommentRequest(@NotBlank @Size(max = 10_000) String body) {
}
