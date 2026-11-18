package com.community.discussion.comment;

import com.community.discussion.support.AbstractCommunityTest;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** The comment sorts: best (Wilson lower bound, z = 1.96), top (score), new (created_at), at both levels, ties created_at ASC then id ASC, cap after sorting. */
class CommentSortTest extends AbstractCommunityTest {

    /** The reference implementation of the Wilson lower bound, in Java. */
    static double wilson(int up, int down) {
        int n = up + down;
        if (n == 0) {
            return 0;
        }
        double z = 1.96;
        double p = (double) up / n;
        return (p + z * z / (2 * n) - z * Math.sqrt((p * (1 - p) + z * z / (4 * n)) / n)) / (1 + z * z / n);
    }

    @Test
    void theWilsonReferenceOnKnownInputs() {
        assertThat(wilson(0, 0)).isZero();
        assertThat(wilson(1, 0)).isCloseTo(0.2065, within(0.0005));       // one upvote is weak evidence
        assertThat(wilson(10, 0)).isCloseTo(0.7225, within(0.0005));
        assertThat(wilson(100, 0)).isCloseTo(0.9630, within(0.0005));
        assertThat(wilson(40, 2)).isGreaterThan(wilson(3, 0));             // lots of evidence beats a perfect tiny sample
        assertThat(wilson(50, 50)).isCloseTo(0.4038, within(0.0005));
    }

    private long insert(long postId, Long parent, long authorId, String body, int up, int down, Instant createdAt) {
        jdbc.sql("INSERT INTO comments (post_id, parent_id, author_id, body, score, upvotes, downvotes, created_at) VALUES (:p, :parent, :a, :b, :score, :up, :down, :ts)")
                .param("p", postId).param("parent", parent).param("a", authorId).param("b", body).param("score", up - down)
                .param("up", up).param("down", down).param("ts", LocalDateTime.ofInstant(createdAt, ZoneOffset.UTC)).update();
        return jdbc.sql("SELECT MAX(id) FROM comments WHERE post_id = :p").param("p", postId).query(Long.class).single();
    }

    private List<Long> topLevel(long post, String sort) throws Exception {
        String json = body(call(HttpMethod.GET, null, "/api/posts/" + post + (sort == null ? "" : "?commentSort=" + sort), null).andReturn());
        return JsonPath.<List<Number>>read(json, "$.comments[*].id").stream().map(Number::longValue).toList();
    }

    private List<Long> replies(long post, String sort, int index) throws Exception {
        String json = body(call(HttpMethod.GET, null, "/api/posts/" + post + "?commentSort=" + sort, null).andReturn());
        return JsonPath.<List<Number>>read(json, "$.comments[" + index + "].replies[*].id").stream().map(Number::longValue).toList();
    }

    @Test
    void bestTopAndNewOrderBothLevelsAndTheDefaultIsBest() throws Exception {
        Session owner = registerAndLogin();
        String slug = createCommunity(owner, "PUBLIC");
        long post = createPostIn(slug, owner, "Thread", "text");
        Instant t0 = Instant.parse("2026-01-01T00:00:00Z");
        // (up, down): evidence matters for "best"; score alone ranks differently for "top"
        long tiny = insert(post, null, owner.id(), "tiny perfect", 3, 0, t0.plusSeconds(1));      // score 3,  wilson 0.44
        long proven = insert(post, null, owner.id(), "proven", 40, 2, t0.plusSeconds(2));         // score 38, wilson 0.84
        long split = insert(post, null, owner.id(), "split", 100, 100, t0.plusSeconds(3));        // score 0,   wilson 0.43
        long unvoted = insert(post, null, owner.id(), "unvoted", 0, 0, t0.plusSeconds(4));        // score 0,   wilson 0
        long negative = insert(post, null, owner.id(), "negative", 1, 9, t0.plusSeconds(5));      // score -8,  wilson 0.02
        long r1 = insert(post, proven, owner.id(), "reply 1", 1, 0, t0.plusSeconds(10));
        long r2 = insert(post, proven, owner.id(), "reply 2", 20, 1, t0.plusSeconds(11));
        long r3 = insert(post, proven, owner.id(), "reply 3", 0, 0, t0.plusSeconds(12));

        List<Long> byWilson = new ArrayList<>(List.of(tiny, proven, split, unvoted, negative));
        byWilson.sort(Comparator.comparingDouble((Long id) -> wilsonOf(id)).reversed());
        assertThat(topLevel(post, "best")).as("best").containsExactlyElementsOf(byWilson);
        assertThat(topLevel(post, null)).as("the default is best").isEqualTo(topLevel(post, "best"));
        assertThat(topLevel(post, "best")).containsExactly(proven, tiny, split, negative, unvoted); // hand-computed above (negative has 1 up: wilson 0.018 > 0)

        assertThat(topLevel(post, "top")).containsExactly(proven, tiny, split, unvoted, negative); // 38, 3, 0 (ties: created ASC), 0, -8
        assertThat(topLevel(post, "new")).containsExactly(negative, unvoted, split, proven, tiny);

        int index = topLevel(post, "best").indexOf(proven);
        assertThat(replies(post, "best", index)).as("replies are sorted by the same key").containsExactly(r2, r1, r3);
        assertThat(replies(post, "top", topLevel(post, "top").indexOf(proven))).containsExactly(r2, r1, r3);
        assertThat(replies(post, "new", topLevel(post, "new").indexOf(proven))).containsExactly(r3, r2, r1);
    }

    private double wilsonOf(long id) {
        return jdbc.sql("SELECT upvotes, downvotes FROM comments WHERE id = :id").param("id", id)
                .query((rs, n) -> wilson(rs.getInt("upvotes"), rs.getInt("downvotes"))).single();
    }

    @Test
    void theSqlWilsonMatchesTheJavaReferenceOnManyPairs() throws Exception {
        Session owner = registerAndLogin();
        String slug = createCommunity(owner, "PUBLIC");
        long post = createPostIn(slug, owner, "Thread", "text");
        Instant t0 = Instant.parse("2026-01-01T00:00:00Z");
        List<long[]> made = new ArrayList<>();
        int[][] pairs = {{0, 0}, {1, 0}, {5, 5}, {50, 3}, {500, 1}, {2, 40}, {1000, 1000}, {7, 0}, {13, 4}, {99, 1}, {3, 17}};
        for (int i = 0; i < pairs.length; i++) {
            made.add(new long[]{insert(post, null, owner.id(), "c" + i, pairs[i][0], pairs[i][1], t0.plusSeconds(i)), i});
        }
        List<Long> expected = made.stream().sorted(Comparator.<long[]>comparingDouble(m -> wilson(pairs[(int) m[1]][0], pairs[(int) m[1]][1])).reversed()
                .thenComparingLong(m -> m[1])).map(m -> m[0]).toList(); // ties: created ASC = insertion order
        assertThat(topLevel(post, "best")).containsExactlyElementsOf(expected);
    }

    @Test
    void theTwoHundredCapAppliesAfterSortingAndTheBestAreKept() throws Exception {
        Session owner = registerAndLogin();
        String slug = createCommunity(owner, "PUBLIC");
        long post = createPostIn(slug, owner, "Thread", "text");
        Instant t0 = Instant.parse("2026-01-01T00:00:00Z");
        List<Long> byQuality = new ArrayList<>();
        for (int i = 0; i < 205; i++) {
            byQuality.add(insert(post, null, owner.id(), "c" + i, i, 0, t0.plusSeconds(i))); // i upvotes, no downvotes: later = better
        }
        List<Long> best = topLevel(post, "best");
        assertThat(best).hasSize(ThreadQuery.MAX_TOP_LEVEL_COMMENTS);
        assertThat(best).as("the 5 worst (0..4 votes) are the ones cut").doesNotContain(byQuality.get(0), byQuality.get(1), byQuality.get(2), byQuality.get(3), byQuality.get(4));
        assertThat(best.getFirst()).isEqualTo(byQuality.get(204));
        // with "new" the cut is by recency instead: the 5 OLDEST are cut
        List<Long> newest = topLevel(post, "new");
        assertThat(newest).hasSize(200).doesNotContain(byQuality.get(0), byQuality.get(4)).contains(byQuality.get(5));
    }

    @Test
    void anUnknownCommentSortIs400() throws Exception {
        Session owner = registerAndLogin();
        String slug = createCommunity(owner, "PUBLIC");
        long post = createPostIn(slug, owner, "Thread", "text");
        assertThat(statusOf(HttpMethod.GET, null, "/api/posts/" + post + "?commentSort=hot", null)).isEqualTo(400);
        assertThat(statusOf(HttpMethod.GET, null, "/api/posts/" + post + "?commentSort=BEST", null)).isEqualTo(200);
    }
}
