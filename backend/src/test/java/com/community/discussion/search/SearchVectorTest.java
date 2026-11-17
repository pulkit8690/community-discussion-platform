package com.community.discussion.search;

import com.community.discussion.admin.ReindexService;
import com.community.discussion.indexing.QdrantIndex;
import com.community.discussion.support.AbstractIndexingTest;
import com.community.discussion.support.FakeEmbeddingModel;
import com.community.discussion.support.RedisFreezer;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.MeterRegistry;
import io.qdrant.client.grpc.Collections.Distance;
import io.qdrant.client.grpc.Collections.VectorParams;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.ResultActions;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.closeTo;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Search against real MySQL, Redpanda and Qdrant with the fake 384-d model. Similarities are controlled: the query text is
 * pinned to the first axis and each post point is overwritten with a vector at a chosen angle, so cosine = cos(angle).
 * (Posts are first indexed by the real consumer, which proves the pipeline feeds search; the overwrite only sets the angle.)
 */
class SearchVectorTest extends AbstractIndexingTest {

    @Autowired
    private QdrantIndex qdrantIndex;
    @Autowired
    private ReindexService reindex;
    @Autowired
    @Qualifier("searchEmbeddingBreaker")
    private CircuitBreaker searchBreaker;
    @Autowired
    private MeterRegistry meters;

    @AfterEach
    void resetSearchBreaker() {
        searchBreaker.reset();
    }

    private static String token() {
        return "tok" + UUID.randomUUID().toString().replace("-", "").substring(0, 14);
    }

    /** Every test gets its own pair of axes, so points left in the shared collection by other tests are orthogonal to its query. */
    private static final java.util.concurrent.atomic.AtomicInteger NEXT_AXIS = new java.util.concurrent.atomic.AtomicInteger();
    private final int axis = NEXT_AXIS.getAndAdd(2);

    private float[] atAngle(double degrees) {
        float[] v = new float[FakeEmbeddingModel.DIMENSIONS];
        v[axis] = (float) Math.cos(Math.toRadians(degrees));
        v[axis + 1] = (float) Math.sin(Math.toRadians(degrees));
        return v;
    }

    /** Creates a post, waits until the real pipeline indexed it, then moves its point to the given angle from the query. */
    private long indexedPostAt(Session author, String slug, String title, double degrees) throws Exception {
        long id = createPostIn(slug, author, title, "body of " + title);
        awaitIndexed(id);
        qdrantIndex.upsert(id, atAngle(degrees));
        return id;
    }

    private String pinnedQuery() {
        String q = "query " + token();
        embedding.pin(q, atAngle(0));
        return q;
    }

    private ResultActions search(String q) throws Exception {
        return mvc.perform(get("/api/search").param("q", q));
    }

    // ---- vector path ---------------------------------------------------------------------------

    @Test
    void servesVectorHitsInSimilarityOrderHydratedFromMySqlAndCountsThem() throws Exception {
        Session author = registerAndLogin();
        String q = pinnedQuery();
        long far = indexedPostAt(author, "java", "Far " + token(), 40);   // cos 0.766
        long near = indexedPostAt(author, "java", "Near " + token(), 0);  // cos 1.0
        long mid = indexedPostAt(author, "databases", "Mid " + token(), 20); // cos 0.940
        addComment(author, near, "a comment");
        double before = meters.counter("search_served", "path", "vector").count();

        search(q).andExpect(status().isOk())
                .andExpect(jsonPath("$.servedBy").value("vector"))
                .andExpect(jsonPath("$.results[0].id").value(near))
                .andExpect(jsonPath("$.results[1].id").value(mid))
                .andExpect(jsonPath("$.results[2].id").value(far))
                .andExpect(jsonPath("$.results[0].similarity").value(closeTo(1.0, 0.001)))
                .andExpect(jsonPath("$.results[1].similarity").value(closeTo(0.940, 0.001)))
                .andExpect(jsonPath("$.results[0].communitySlug").value("java"))
                .andExpect(jsonPath("$.results[1].communitySlug").value("databases"))
                .andExpect(jsonPath("$.results[0].authorName").value(author.username()))
                .andExpect(jsonPath("$.results[0].commentCount").value(1))
                .andExpect(jsonPath("$.results[0].title").value(org.hamcrest.Matchers.startsWith("Near ")));
        assertThat(meters.counter("search_served", "path", "vector").count()).isEqualTo(before + 1);
    }

    @Test
    void theRelativeCutDropsTheWeakTailAndKeepsTheStrongOnes() throws Exception {
        Session author = registerAndLogin();
        String q = pinnedQuery();
        long best = indexedPostAt(author, "java", "Best " + token(), 0);        // 1.00
        long strong = indexedPostAt(author, "java", "Strong " + token(), 25);   // 0.906 >= 0.6
        long weak = indexedPostAt(author, "java", "Weak " + token(), 66);       // 0.407 < 0.6

        String json = search(q).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(json).contains("\"id\":" + best).contains("\"id\":" + strong).doesNotContain("\"id\":" + weak + ",");
    }

    @Test
    void aDeletedPostAndAPostInADeletedCommunityAreNeverReturnedEvenWhileTheirPointsAreStillInQdrant() throws Exception {
        Session author = registerAndLogin();
        String q = pinnedQuery();
        long live = indexedPostAt(author, "java", "Live " + token(), 0);
        long deleted = indexedPostAt(author, "java", "Deleted " + token(), 5);
        String slug = "v_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        postAs(author.token(), "/api/communities", "{\"slug\":\"" + slug + "\",\"name\":\"Doomed\"}").andExpect(status().isCreated());
        long inDoomed = indexedPostAt(author, slug, "Doomed " + token(), 10);
        // soft-delete behind the pipeline's back (SQL, so no post.deleted event removes the points)
        jdbc.sql("UPDATE posts SET deleted_at = UTC_TIMESTAMP(3) WHERE id = :id").param("id", deleted).update();
        jdbc.sql("UPDATE communities SET deleted_at = UTC_TIMESTAMP(3) WHERE slug = :s").param("s", slug).update();
        assertThat(pointsForPost(deleted)).as("the deleted post is still in Qdrant").isEqualTo(1);
        assertThat(pointsForPost(inDoomed)).isEqualTo(1);

        search(q).andExpect(status().isOk())
                .andExpect(jsonPath("$.servedBy").value("vector"))
                .andExpect(jsonPath("$.results[?(@.id == " + live + ")]").isNotEmpty())
                .andExpect(jsonPath("$.results[?(@.id == " + deleted + ")]").isEmpty())
                .andExpect(jsonPath("$.results[?(@.id == " + inDoomed + ")]").isEmpty());
    }

    /** The private community's post is in Qdrant like any other; hydration through the visibility predicate decides who gets it. */
    @Test
    void aPrivatePostIsNeverReturnedToAnonymousOutsidersOrPendingUsersButIsToActiveMembers() throws Exception {
        Session owner = registerAndLogin();
        Session outsider = registerAndLogin();
        Session pending = registerAndLogin();
        Session member = registerAndLogin();
        String slug = "p_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        postAs(owner.token(), "/api/communities", "{\"slug\":\"" + slug + "\",\"name\":\"Closed\",\"visibility\":\"PRIVATE\"}").andExpect(status().isCreated());
        jdbc.sql("INSERT INTO community_members (community_id, user_id, role, status, created_at) VALUES ((SELECT id FROM communities WHERE slug = :s), :u, 'MEMBER', 'PENDING', UTC_TIMESTAMP(3))")
                .param("s", slug).param("u", pending.id()).update();
        jdbc.sql("INSERT INTO community_members (community_id, user_id, role, status, created_at) VALUES ((SELECT id FROM communities WHERE slug = :s), :u, 'MEMBER', 'ACTIVE', UTC_TIMESTAMP(3))")
                .param("s", slug).param("u", member.id()).update();
        String q = pinnedQuery();
        long privatePost = indexedPostAt(owner, slug, "Closed " + token(), 0);
        long publicPost = indexedPostAt(owner, "java", "Open " + token(), 5);

        for (String token : new String[]{null, outsider.token(), pending.token()}) {
            var request = get("/api/search").param("q", q);
            if (token != null) {
                request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
            }
            mvc.perform(request).andExpect(status().isOk()).andExpect(jsonPath("$.servedBy").value("vector"))
                    .andExpect(jsonPath("$.results[?(@.id == " + privatePost + ")]").isEmpty())
                    .andExpect(jsonPath("$.results[?(@.id == " + publicPost + ")]").isNotEmpty());
        }
        for (Session reader : new Session[]{member, owner}) {
            mvc.perform(get("/api/search").param("q", q).header(HttpHeaders.AUTHORIZATION, "Bearer " + reader.token()))
                    .andExpect(jsonPath("$.results[0].id").value(privatePost)); // the best match, now visible
        }
        jdbc.sql("DELETE FROM community_members WHERE community_id = (SELECT id FROM communities WHERE slug = :s)").param("s", slug).update();
        jdbc.sql("UPDATE communities SET deleted_at = UTC_TIMESTAMP(3) WHERE slug = :s").param("s", slug).update(); // soft-deleted: no cleanup of rows other tests could see
    }

    // ---- the fallback --------------------------------------------------------------------------

    @Test
    void aModelThatThrowsIs200WithTheKeywordFallback() throws Exception {
        Session author = registerAndLogin();
        String token = token();
        long id = createPost(author, "Fallback " + token, "body");
        awaitIndexed(id);
        double before = meters.counter("search_served", "path", "fulltext").count();

        embedding.setFailing(true);
        try {
            search(token).andExpect(status().isOk())
                    .andExpect(jsonPath("$.servedBy").value("fulltext"))
                    .andExpect(jsonPath("$.results[0].id").value(id));
        } finally {
            embedding.setFailing(false);
        }
        assertThat(meters.counter("search_served", "path", "fulltext").count()).isEqualTo(before + 1);
    }

    @Test
    void anOpenBreakerServesTheFallbackWithoutCallingTheModel() throws Exception {
        Session author = registerAndLogin();
        String token = token();
        long id = createPost(author, "Breaker " + token, "body");
        awaitIndexed(id);

        searchBreaker.transitionToOpenState();
        int callsBefore = embedding.calls();
        search(token).andExpect(status().isOk())
                .andExpect(jsonPath("$.servedBy").value("fulltext"))
                .andExpect(jsonPath("$.results[0].id").value(id));
        assertThat(embedding.calls()).as("the model was not called").isEqualTo(callsBefore);
    }

    @Test
    void repeatedEmbeddingFailuresOpenTheSearchBreakerAndNotTheIndexingBreaker() throws Exception {
        embedding.setFailing(true);
        try {
            for (int i = 0; i < 6; i++) {
                search("anything " + i).andExpect(status().isOk()).andExpect(jsonPath("$.servedBy").value("fulltext"));
            }
        } finally {
            embedding.setFailing(false);
        }
        assertThat(searchBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(breaker.getState()).as("the consumer breaker is a different instance").isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void qdrantDownServesTheFallback() throws Exception {
        Session author = registerAndLogin();
        String token = token();
        long id = createPost(author, "Qdrant down " + token, "body");
        awaitIndexed(id);

        RedisFreezer freezer = new RedisFreezer(qdrantContainer); // docker pause: connections stay open, nothing answers
        freezer.freeze();
        try {
            search(token).andExpect(status().isOk())
                    .andExpect(jsonPath("$.servedBy").value("fulltext"))
                    .andExpect(jsonPath("$.results[0].id").value(id));
        } finally {
            freezer.thaw();
        }
    }

    @Test
    void anEmptyCollectionAndAMissingCollectionBothFallBackToKeywordsAndReindexRestoresTheVectorPath() throws Exception {
        Session author = registerAndLogin();
        String token = token();
        String q = "restore " + token;
        long id = createPost(author, "Restore " + token, "body");
        awaitIndexed(id);
        embedding.pin(q, atAngle(0));
        try {
            // an EMPTY collection: zero vector hits
            qdrant.deleteCollectionAsync(qdrantProperties.collection()).get();
            qdrant.createCollectionAsync(qdrantProperties.collection(), VectorParams.newBuilder()
                    .setSize(FakeEmbeddingModel.DIMENSIONS).setDistance(Distance.Cosine).build()).get();
            search(q).andExpect(status().isOk()).andExpect(jsonPath("$.servedBy").value("fulltext"))
                    .andExpect(jsonPath("$.results[?(@.id == " + id + ")]").isNotEmpty());

            // a MISSING collection: Qdrant answers NOT_FOUND
            qdrant.deleteCollectionAsync(qdrantProperties.collection()).get();
            search(q).andExpect(status().isOk()).andExpect(jsonPath("$.servedBy").value("fulltext"));
        } finally {
            reindex.reindex();
        }
        // after the reindex the post is back in the index under its deterministic id
        assertThat(pointsForPost(id)).isEqualTo(1);
    }

    // ---- reindex -------------------------------------------------------------------------------

    private ResultActions reindexCall(String key) throws Exception {
        var request = post("/api/admin/reindex");
        if (key != null) {
            request.header("X-Admin-Key", key);
        }
        return mvc.perform(request);
    }

    @Test
    void reindexNeedsTheRightKeyAndATokenIsNotEnough() throws Exception {
        Session user = registerAndLogin();
        reindexCall(null).andExpect(status().isUnauthorized());
        reindexCall("wrong-key").andExpect(status().isUnauthorized());
        reindexCall("").andExpect(status().isUnauthorized());
        mvc.perform(post("/api/admin/reindex").header(HttpHeaders.AUTHORIZATION, "Bearer " + user.token())).andExpect(status().isUnauthorized());
    }

    @Test
    void wipeTheCollectionReindexAndSearchWorksAgainIdempotentlyAndSkippingDeletedPosts() throws Exception {
        Session author = registerAndLogin();
        String token = token();
        String q = "wipe " + token;
        embedding.pin(q, atAngle(0));
        long live = createPost(author, "Wipe " + token, "live body");
        long deleted = createPost(author, "Wiped deleted " + token, "doomed body");
        awaitIndexed(live);
        awaitIndexed(deleted);
        qdrantIndex.upsert(live, atAngle(0)); // so the pinned query matches it exactly
        jdbc.sql("UPDATE posts SET deleted_at = UTC_TIMESTAMP(3) WHERE id = :id").param("id", deleted).update(); // no event
        assertThat(pointsForPost(deleted)).isEqualTo(1);

        qdrant.deleteCollectionAsync(qdrantProperties.collection()).get(); // wipe
        search(q).andExpect(jsonPath("$.servedBy").value("fulltext"));

        reindexCall("test-admin-key").andExpect(status().isOk())
                .andExpect(jsonPath("$.indexed").isNumber())
                .andExpect(jsonPath("$.removed").isNumber())
                .andExpect(jsonPath("$.batches").isNumber());
        assertThat(pointsForPost(live)).isEqualTo(1);
        assertThat(pointsForPost(deleted)).as("a deleted post is not indexed").isZero();
        // the reindexed point carries the REAL embedding of title + body, not the pinned angle: search by its own text
        String own = "Wipe " + token + "\n\nlive body";
        search(own).andExpect(jsonPath("$.servedBy").value("vector")).andExpect(jsonPath("$.results[0].id").value(live));

        reindexCall("test-admin-key").andExpect(status().isOk()); // idempotent
        assertThat(pointsForPost(live)).isEqualTo(1);
    }

    @Test
    void reindexStopsWithA503AndSaysSoWhenTheModelIsDown() throws Exception {
        Session author = registerAndLogin();
        awaitIndexed(createPost(author, "Reindex me " + token(), "body"));
        embedding.setFailing(true);
        try {
            reindexCall("test-admin-key").andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.title").value("Reindex interrupted"))
                    .andExpect(jsonPath("$.indexed").isNumber());
        } finally {
            embedding.setFailing(false);
        }
    }

    @Test
    void thereIsNoResultsListLongerThanK() throws Exception {
        Session author = registerAndLogin();
        String q = pinnedQuery();
        for (int i = 0; i < 12; i++) {
            indexedPostAt(author, "java", "Many " + i + " " + token(), i);
        }
        search(q).andExpect(status().isOk()).andExpect(jsonPath("$.results", hasSize(10)));
    }
}
