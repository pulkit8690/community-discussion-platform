package com.community.discussion.feed;

import com.community.discussion.support.AbstractContentTest;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The hot feed. Every test uses its own brand-new community (so other tests' posts never leak in) and a fixed
 * Clock; posts are inserted by SQL with an explicit created_at and score. No Thread.sleep.
 */
class FeedEndpointTest extends AbstractContentTest {

    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");

    private Session author;
    private String slug;
    private long communityId;
    private final List<Long> createdCommunities = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        clock.set(NOW);
        author = registerAndLogin();
        slug = "feed-" + UUID.randomUUID().toString().substring(0, 12);
        jdbc.sql("INSERT INTO communities (slug, name, created_at) VALUES (:s, :s, UTC_TIMESTAMP(3))")
                .param("s", slug).update();
        communityId = jdbc.sql("SELECT id FROM communities WHERE slug = :s").param("s", slug).query(Long.class).single();
        createdCommunities.add(communityId);
    }

    /**
     * The database is shared by every test class, and other tests assert exactly the 5 seeded communities, so this
     * class removes what it created: replies, then comments, then posts, then the communities.
     */
    @AfterEach
    void removeWhatThisTestCreated() {
        String posts = "SELECT id FROM posts WHERE community_id IN (:ids)";
        jdbc.sql("DELETE FROM comments WHERE parent_id IS NOT NULL AND post_id IN (" + posts + ")")
                .param("ids", createdCommunities).update();
        jdbc.sql("DELETE FROM comments WHERE post_id IN (" + posts + ")").param("ids", createdCommunities).update();
        jdbc.sql("DELETE FROM posts WHERE community_id IN (:ids)").param("ids", createdCommunities).update();
        jdbc.sql("DELETE FROM communities WHERE id IN (:ids)").param("ids", createdCommunities).update();
    }

    // ---- ordering: the never-cut hot-order tests ----------------------------------------------

    /** Three posts whose hot order differs from both "by score" and "by newest"; the test computes the formula itself. */
    @Test
    void postsComeBackInTheOrderOfTheHotFormula() throws Exception {
        long old = insertPost(50, NOW.minus(Duration.ofHours(10)));        // 50 / 12^1.5   = 1.20
        long mid = insertPost(20, NOW.minus(Duration.ofHours(1)));         // 20 / 3^1.5    = 3.85
        long fresh = insertPost(5, NOW.minus(Duration.ofMinutes(30)));     //  5 / 2.5^1.5  = 1.27

        record Candidate(long id, double hot) { }
        List<Candidate> expected = new ArrayList<>(List.of(
                new Candidate(old, hot(50, NOW.minus(Duration.ofHours(10)))),
                new Candidate(mid, hot(20, NOW.minus(Duration.ofHours(1)))),
                new Candidate(fresh, hot(5, NOW.minus(Duration.ofMinutes(30))))));
        expected.sort(Comparator.comparingDouble(Candidate::hot).reversed());

        assertThat(ids(feedJson(0, 20))).containsExactlyElementsOf(expected.stream().map(Candidate::id).toList());
        // and the fixture is meaningful: this is neither score order nor recency order
        assertThat(expected.stream().map(Candidate::id).toList()).containsExactly(mid, fresh, old);
    }

    @Test
    void aVeryHighScorePostOlderThanSevenDaysIsAbsent() throws Exception {
        long recent = insertPost(1, NOW.minus(Duration.ofHours(1)));
        insertPost(1_000_000, NOW.minus(Duration.ofDays(8)));

        assertThat(ids(feedJson(0, 20))).containsExactly(recent);
    }

    /** The window is strict: exactly 7 days old is out, one millisecond younger is in. */
    @Test
    void theSevenDayWindowBoundaryIsStrict() throws Exception {
        insertPost(100, NOW.minus(Duration.ofDays(7)));
        long justInside = insertPost(100, NOW.minus(Duration.ofDays(7)).plusMillis(1));

        assertThat(ids(feedJson(0, 20))).containsExactly(justInside);
    }

    /**
     * Equal score, 10 minutes apart, and the OLDER post inserted last (higher id). With integer hours both ages
     * would be 0, the rank would tie, and id DESC would put the older one first. Fractional age puts the newer first.
     */
    @Test
    void ageIsFractionalSoTheNewerOfTwoEqualScoresRanksFirst() throws Exception {
        long newer = insertPost(10, NOW.minus(Duration.ofMinutes(5)));
        long older = insertPost(10, NOW.minus(Duration.ofMinutes(15)));

        assertThat(older).isGreaterThan(newer);
        assertThat(ids(feedJson(0, 20))).containsExactly(newer, older);
    }

    @Test
    void whenRankIsTiedTheHigherIdComesFirst() throws Exception {
        Instant sameInstant = NOW.minus(Duration.ofHours(2));
        long first = insertPost(10, sameInstant);
        long second = insertPost(10, sameInstant);
        long third = insertPost(10, sameInstant);

        assertThat(ids(feedJson(0, 20))).containsExactly(third, second, first);
    }

    /** A created_at after :now has a negative age; it is clamped to 0, so no error and it ranks as brand new. */
    @Test
    void aPostDatedInTheFutureDoesNotBreakTheQuery() throws Exception {
        long future = insertPost(10, NOW.plus(Duration.ofDays(1)));
        long normal = insertPost(10, NOW.minus(Duration.ofHours(3)));
        long negative = insertPost(-5, NOW.plus(Duration.ofHours(1)));

        mvc.perform(get("/api/communities/" + slug + "/feed")).andExpect(status().isOk());
        // age 0 behaves like "just posted": 10 / 2^1.5 beats 10 / 5^1.5; a negative score sorts last
        assertThat(ids(feedJson(0, 20))).containsExactly(future, normal, negative);
    }

    @Test
    void postsOfAnotherCommunityNeverAppear() throws Exception {
        long mine = insertPost(5, NOW.minus(Duration.ofHours(1)));
        String otherSlug = "feed-" + UUID.randomUUID().toString().substring(0, 12);
        jdbc.sql("INSERT INTO communities (slug, name, created_at) VALUES (:s, :s, UTC_TIMESTAMP(3))")
                .param("s", otherSlug).update();
        long otherCommunity = jdbc.sql("SELECT id FROM communities WHERE slug = :s").param("s", otherSlug)
                .query(Long.class).single();
        createdCommunities.add(otherCommunity);
        long theirs = insertPostIn(otherCommunity, 999, NOW.minus(Duration.ofMinutes(1)));

        assertThat(ids(feedJson(0, 20))).containsExactly(mine);
        String theirFeed = body(mvc.perform(get("/api/communities/" + otherSlug + "/feed")).andReturn());
        assertThat(ids(theirFeed)).containsExactly(theirs);
    }

    // ---- paging, params, errors ---------------------------------------------------------------

    @Test
    void pagesDoNotOverlapAndHasNextIsCorrect() throws Exception {
        Set<Long> inserted = new HashSet<>();
        for (int i = 0; i < 25; i++) {
            inserted.add(insertPost(i, NOW.minus(Duration.ofMinutes(10L * i))));
        }

        String p0 = feedJson(0, 10);
        String p1 = feedJson(1, 10);
        String p2 = feedJson(2, 10);
        String p3 = feedJson(3, 10);

        assertThat(ids(p0)).hasSize(10);
        assertThat(ids(p1)).hasSize(10);
        assertThat(ids(p2)).hasSize(5);
        assertThat(ids(p3)).isEmpty();
        assertThat((Boolean) JsonPath.read(p0, "$.hasNext")).isTrue();
        assertThat((Boolean) JsonPath.read(p1, "$.hasNext")).isTrue();
        assertThat((Boolean) JsonPath.read(p2, "$.hasNext")).isFalse();
        assertThat((Boolean) JsonPath.read(p3, "$.hasNext")).isFalse();
        assertThat((Integer) JsonPath.read(p1, "$.page")).isEqualTo(1);
        assertThat((Integer) JsonPath.read(p1, "$.size")).isEqualTo(10);

        List<Long> all = new ArrayList<>();
        all.addAll(ids(p0));
        all.addAll(ids(p1));
        all.addAll(ids(p2));
        assertThat(all).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(inserted);
    }

    @Test
    void exactlyFullLastPageHasNoNext() throws Exception {
        for (int i = 0; i < 20; i++) {
            insertPost(i, NOW.minus(Duration.ofMinutes(i)));
        }
        // defaults: page 0, size 20
        mvc.perform(get("/api/communities/" + slug + "/feed"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.items", hasSize(20)))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.hasNext").value(false));
    }

    @ParameterizedTest(name = "{0} is a 400")
    @ValueSource(strings = {"page=-1", "size=51", "size=0", "size=-3", "page=abc", "size=2.5", "page=99999999999"})
    void invalidPagingParametersAre400(String query) throws Exception {
        mvc.perform(get("/api/communities/" + slug + "/feed?" + query))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void theLargestAllowedSizeWorks() throws Exception {
        mvc.perform(get("/api/communities/" + slug + "/feed?size=50")).andExpect(status().isOk());
    }

    @Test
    void anUnknownCommunityIs404() throws Exception {
        mvc.perform(get("/api/communities/no-such-community/feed"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("Community not found."));
    }

    // ---- item contents ------------------------------------------------------------------------

    @Test
    void commentCountCountsCommentsAndRepliesPerPost() throws Exception {
        long busy = insertPost(5, NOW.minus(Duration.ofHours(1)));
        long quiet = insertPost(1, NOW.minus(Duration.ofHours(1)));
        long other = insertPost(1, NOW.minus(Duration.ofHours(1)));
        long c1 = addComment(author, busy, "first");
        addComment(author, busy, "second");
        addReply(author, c1, "reply one");
        addReply(author, c1, "reply two");
        addComment(author, other, "elsewhere");

        String json = feedJson(0, 20);

        assertThat(commentCount(json, busy)).isEqualTo(4);
        assertThat(commentCount(json, quiet)).isZero();
        assertThat(commentCount(json, other)).isEqualTo(1);
    }

    @Test
    void itemsCarryAPreviewOf200CharactersAndOnlyTheAuthorId() throws Exception {
        long longPost = insertPost(1, NOW.minus(Duration.ofHours(2)), "L".repeat(500));
        long shortPost = insertPost(1, NOW.minus(Duration.ofHours(1)), "short body");

        String json = feedJson(0, 20);

        assertThat(JsonPath.<List<String>>read(json, "$.items[?(@.id == " + longPost + ")].bodyPreview").get(0))
                .isEqualTo("L".repeat(200));
        assertThat(JsonPath.<List<String>>read(json, "$.items[?(@.id == " + shortPost + ")].bodyPreview").get(0))
                .isEqualTo("short body");
        assertThat(json).doesNotContain("\"body\"").doesNotContain(author.email())
                .doesNotContainIgnoringCase("email");
        assertThat(((Number) JsonPath.read(json, "$.items[0].authorId")).longValue()).isEqualTo(author.id());
        assertThat((Integer) JsonPath.read(json, "$.items[0].communityId")).isEqualTo((int) communityId);
        assertThat((String) JsonPath.read(json, "$.items[0].createdAt")).endsWith("Z");
    }

    // ---- helpers ------------------------------------------------------------------------------

    private long insertPost(int score, Instant createdAt) {
        return insertPostIn(communityId, score, createdAt, "body");
    }

    private long insertPost(int score, Instant createdAt, String body) {
        return insertPostIn(communityId, score, createdAt, body);
    }

    private long insertPostIn(long community, int score, Instant createdAt) {
        return insertPostIn(community, score, createdAt, "body");
    }

    private long insertPostIn(long community, int score, Instant createdAt, String body) {
        var keys = new org.springframework.jdbc.support.GeneratedKeyHolder();
        jdbc.sql("INSERT INTO posts (community_id, author_id, title, body, score, created_at) "
                        + "VALUES (:c, :a, 'post', :body, :score, :at)")
                .param("c", community).param("a", author.id()).param("body", body).param("score", score)
                .param("at", LocalDateTime.ofInstant(createdAt, ZoneOffset.UTC))
                .update(keys);
        return keys.getKey().longValue();
    }

    /** The formula, computed in Java from the same inputs: score / (age_hours + 2) ^ 1.5 with a fractional age. */
    private static double hot(int score, Instant createdAt) {
        double ageHours = Math.max(Duration.between(createdAt, NOW).toSeconds(), 0) / 3600.0;
        return score / Math.pow(ageHours + 2, 1.5);
    }

    private String feedJson(int page, int size) throws Exception {
        return body(mvc.perform(get("/api/communities/" + slug + "/feed?page=" + page + "&size=" + size))
                .andExpect(status().isOk()).andReturn());
    }

    private static List<Long> ids(String json) {
        List<Number> raw = JsonPath.read(json, "$.items[*].id");
        return raw.stream().map(Number::longValue).toList();
    }

    private static int commentCount(String json, long postId) {
        return ((Number) JsonPath.<List<Object>>read(json, "$.items[?(@.id == " + postId + ")].commentCount").get(0)).intValue();
    }
}
