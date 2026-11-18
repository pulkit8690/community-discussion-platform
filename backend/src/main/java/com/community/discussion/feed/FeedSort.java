package com.community.discussion.feed;

import com.community.discussion.common.BadInputException;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Locale;

/**
 * The five ways to order a community feed. Each has a SQL sort key (higher first; ties always by id DESC) and a candidate window:
 *
 * <ul>
 *   <li><b>hot</b>: {@code score / (age_hours + 2) ^ 1.5} over the last 7 days (the ranking of the plan; the only cached sort).</li>
 *   <li><b>new</b>: {@code created_at}, NO window: every post is reachable (this removes the "older posts disappear" limit of hot).</li>
 *   <li><b>top</b>: {@code score} within the period {@code t}.</li>
 *   <li><b>rising</b>: {@code score / (age_hours + 2) ^ 2.0} over the last 24 hours (our own definition: a steeper age penalty than hot, so a
 *       fresh post that is already collecting votes beats an older, higher-scored one).</li>
 *   <li><b>controversial</b>: within the period {@code t}, 0 when nobody voted one way, else {@code (up + down) ^ (min / max)}: many votes AND an even split.</li>
 * </ul>
 * {@code age_hours} is fractional and clamped at 0 (a future-dated post must not make POW() fail), taken from the bound {@code :now}.
 */
public enum FeedSort {
    HOT("score / POW(GREATEST(TIMESTAMPDIFF(SECOND, created_at, :now), 0) / 3600.0 + 2, 1.5)"),
    NEW("created_at"),
    TOP("score"),
    RISING("score / POW(GREATEST(TIMESTAMPDIFF(SECOND, created_at, :now), 0) / 3600.0 + 2, 2.0)"),
    CONTROVERSIAL("CASE WHEN upvotes = 0 OR downvotes = 0 THEN 0 "
            + "ELSE POW(upvotes + downvotes, LEAST(upvotes, downvotes) / GREATEST(upvotes, downvotes)) END");

    private final String key;

    FeedSort(String key) {
        this.key = key;
    }

    public String key() {
        return key;
    }

    /** The oldest created_at that is still a candidate, or null for no window at all. */
    public Instant windowStart(Instant now, FeedPeriod period) {
        return switch (this) {
            case HOT -> now.minus(Duration.ofDays(7));
            case NEW -> null;
            case RISING -> now.minus(Duration.ofHours(24));
            case TOP, CONTROVERSIAL -> period.start(now);
        };
    }

    public static FeedSort parse(String value) {
        return Arrays.stream(values()).filter(s -> s.name().equals(value.toUpperCase(Locale.ROOT))).findFirst()
                .orElseThrow(() -> new BadInputException("sort", "must be one of hot, new, top, rising, controversial"));
    }
}
