package com.community.discussion.vote;

import com.community.discussion.auth.CurrentUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * PUT is idempotent: the body is the desired state, so repeating a request changes nothing.
 * Voting on your own post or comment is allowed (as on Reddit); nothing here forbids it.
 */
@RestController
public class VoteController {

    private final VoteService votes;

    public VoteController(VoteService votes) {
        this.votes = votes;
    }

    @PutMapping("/api/posts/{id}/vote")
    public VoteResponse votePost(@PathVariable long id, @AuthenticationPrincipal Jwt jwt,
                                 @RequestBody VoteRequest request) {
        return votes.vote(TargetType.POST, id, CurrentUser.id(jwt), parse(request));
    }

    @PutMapping("/api/comments/{id}/vote")
    public VoteResponse voteComment(@PathVariable long id, @AuthenticationPrincipal Jwt jwt,
                                    @RequestBody VoteRequest request) {
        return votes.vote(TargetType.COMMENT, id, CurrentUser.id(jwt), parse(request));
    }

    private static int parse(VoteRequest request) {
        if (request.value() instanceof Integer v && v >= -1 && v <= 1) {
            return v;
        }
        throw new InvalidVoteValueException();
    }
}
