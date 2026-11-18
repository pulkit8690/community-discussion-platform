package com.community.discussion.answer;

import com.community.discussion.common.BadInputException;
import com.community.discussion.search.SearchController;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/search/answer")
public class AnswerController {

    private final AnswerService service;
    private final AnswerRateLimiter limiter;
    private final ClientKeyResolver clients;

    public AnswerController(AnswerService service, AnswerRateLimiter limiter, ClientKeyResolver clients) {
        this.service = service;
        this.limiter = limiter;
        this.clients = clients;
    }

    /**
     * Public. {@code q} follows the same rule as /api/search: 2 to 200 characters after trimming. The answer never depends
     * on who asks (see {@link AnswerService}); the caller (user id, else IP) is only the rate-limit key. The limit is checked
     * before the cache, so cache hits count; a disabled feature answers DISABLED without using up any of the budget.
     * Over the limit: 429 with Retry-After (the search page then simply shows no summary).
     */
    @GetMapping
    public ResponseEntity<?> answer(@RequestParam(name = "q", required = false) String q, HttpServletRequest request,
                                    @AuthenticationPrincipal Jwt jwt) {
        String query = q == null ? "" : q.strip();
        if (query.length() < SearchController.MIN_QUERY || query.length() > SearchController.MAX_QUERY) {
            throw new BadInputException("q", "must be " + SearchController.MIN_QUERY + " to " + SearchController.MAX_QUERY + " characters");
        }
        if (!service.enabled()) {
            return ResponseEntity.ok(AnswerResponse.disabled());
        }
        AnswerRateLimiter.Decision decision = limiter.tryAcquire(clients.keyFor(request, jwt));
        if (!decision.allowed()) {
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many AI answer requests. Try again in a moment.");
            problem.setTitle("Rate limited");
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header("Retry-After", Integer.toString(decision.retryAfterSeconds()))
                    .body(problem);
        }
        return ResponseEntity.ok(service.answer(query));
    }
}
