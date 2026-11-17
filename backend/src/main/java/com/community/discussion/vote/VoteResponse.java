package com.community.discussion.vote;

/** The target's new score and the caller's vote after this request (1, -1, or 0 for none). */
public record VoteResponse(int score, int myVote) {
}
