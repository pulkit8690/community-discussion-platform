package com.community.discussion.vote;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * {@code value} is declared as Object on purpose: Jackson would quietly turn 1.5 or "1" into 1, and the contract
 * is "an integer, exactly 1, -1 or 0". {@link VoteController} accepts only an Integer in that set.
 */
public record VoteRequest(
        @Schema(implementation = Integer.class, allowableValues = {"-1", "0", "1"}, description = "1 up, -1 down, 0 remove my vote")
        Object value) {
}
