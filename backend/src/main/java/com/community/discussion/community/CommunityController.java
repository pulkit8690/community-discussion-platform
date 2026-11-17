package com.community.discussion.community;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/communities")
public class CommunityController {

    private final CommunityRepository communities;

    public CommunityController(CommunityRepository communities) {
        this.communities = communities;
    }

    /** The seeded communities, public. A handful of rows, so no paging. */
    @GetMapping
    public List<CommunityResponse> list() {
        return communities.findAllByOrderByNameAsc().stream().map(CommunityResponse::from).toList();
    }
}
