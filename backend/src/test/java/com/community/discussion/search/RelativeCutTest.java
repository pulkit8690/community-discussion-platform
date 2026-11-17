package com.community.discussion.search;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The relative cut on known similarities (the 0.29 / 0.273 / 0.117 case from the plan). */
class RelativeCutTest {

    private static SearchResult hit(long id, double similarity) {
        return new SearchResult(id, "t" + id, "", 0, "java", "u", Instant.EPOCH, 0, similarity);
    }

    private static List<Long> ids(List<SearchResult> results) {
        return results.stream().map(SearchResult::id).toList();
    }

    @Test
    void dropsHitsBelowCutTimesTheBestAndKeepsTheOrder() {
        List<SearchResult> kept = SearchService.relativeCut(List.of(hit(1, 0.29), hit(2, 0.273), hit(3, 0.117)), 0.6, 10);
        assertThat(ids(kept)).containsExactly(1L, 2L); // 0.117 < 0.6 x 0.29 = 0.174
    }

    @Test
    void theBoundaryIsInclusive() {
        assertThat(ids(SearchService.relativeCut(List.of(hit(1, 0.5), hit(2, 0.3)), 0.6, 10))).containsExactly(1L, 2L);
    }

    @Test
    void theBestHitAlwaysSurvivesEvenWhenItIsWeakOrNegative() {
        assertThat(ids(SearchService.relativeCut(List.of(hit(1, 0.01)), 0.6, 10))).containsExactly(1L);
        assertThat(ids(SearchService.relativeCut(List.of(hit(1, -0.2), hit(2, -0.3)), 0.6, 10))).containsExactly(1L);
        assertThat(ids(SearchService.relativeCut(List.of(hit(1, 0.0), hit(2, 0.0)), 0.6, 10))).containsExactly(1L);
    }

    @Test
    void atMostKResultsAndNothingFromNothing() {
        List<SearchResult> many = java.util.stream.IntStream.range(0, 30).mapToObj(i -> hit(i, 0.9 - i * 0.001)).toList();
        assertThat(SearchService.relativeCut(many, 0.6, 10)).hasSize(10);
        assertThat(SearchService.relativeCut(List.of(), 0.6, 10)).isEmpty();
    }
}
