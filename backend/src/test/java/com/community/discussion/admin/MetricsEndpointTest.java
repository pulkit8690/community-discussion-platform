package com.community.discussion.admin;

import com.community.discussion.support.AbstractIndexingTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * /actuator/metrics is exposed but guarded by the same X-Admin-Key as the reindex endpoint (the indexing test context
 * configures the key "test-admin-key"). Health stays public. The metrics a demo shows must exist: the outbox backlog,
 * what search served, and the feed cache counters.
 */
class MetricsEndpointTest extends AbstractIndexingTest {

    @Test
    void metricsNeedTheAdminKeyAndAUserTokenIsNotEnough() throws Exception {
        Session user = registerAndLogin();
        mvc.perform(get("/actuator/metrics")).andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/metrics/outbox_pending_count")).andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/metrics").header("X-Admin-Key", "wrong")).andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/metrics").header(HttpHeaders.AUTHORIZATION, "Bearer " + user.token())).andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }

    @Test
    void withTheKeyTheDemoMetricsAreThere() throws Exception {
        mvc.perform(get("/api/search").param("q", "anything at all")).andExpect(status().isOk()); // makes search_served exist
        mvc.perform(get("/api/communities/java/feed")).andExpect(status().isOk());                 // and the cache counters

        for (String metric : new String[]{"outbox_pending_count", "search_served", "feed_cache_hit", "feed_cache_miss"}) {
            mvc.perform(get("/actuator/metrics/" + metric).header("X-Admin-Key", "test-admin-key"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.name").value(metric));
        }
    }
}
