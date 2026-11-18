package com.community.discussion.answer;

import com.community.discussion.common.BadInputException;
import com.community.discussion.search.SearchController;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/search/answer")
public class AnswerController {

    private final AnswerService service;

    public AnswerController(AnswerService service) {
        this.service = service;
    }

    /**
     * Public. {@code q} follows the same rule as /api/search: 2 to 200 characters after trimming. The answer never depends
     * on who asks (see {@link AnswerService}); a logged-in user is only used later, as a rate-limit key.
     */
    @GetMapping
    public AnswerResponse answer(@RequestParam(name = "q", required = false) String q) {
        String query = q == null ? "" : q.strip();
        if (query.length() < SearchController.MIN_QUERY || query.length() > SearchController.MAX_QUERY) {
            throw new BadInputException("q", "must be " + SearchController.MIN_QUERY + " to " + SearchController.MAX_QUERY + " characters");
        }
        return service.answer(query);
    }
}
