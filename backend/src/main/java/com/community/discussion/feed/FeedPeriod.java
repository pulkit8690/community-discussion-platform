package com.community.discussion.feed;

import com.community.discussion.common.BadInputException;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Locale;

/** The window {@code t} of the top and controversial sorts, counted back from the application clock (never NOW()). */
public enum FeedPeriod {
    HOUR(Duration.ofHours(1)),
    DAY(Duration.ofHours(24)),
    WEEK(Duration.ofDays(7)),
    MONTH(Duration.ofDays(30)),
    YEAR(Duration.ofDays(365)),
    /** Accepted as "all" but capped at one year: an unbounded scan of a big community missed the 200 ms target (283-468 ms at 100k posts). */
    ALL(Duration.ofDays(365));

    private final Duration length;


    FeedPeriod(Duration length) {
        this.length = length;
    }

    /** The oldest created_at inside the period (ALL is the same 365 days as YEAR). */
    public Instant start(Instant now) {
        return now.minus(length);
    }

    public static FeedPeriod parse(String value) {
        return Arrays.stream(values()).filter(p -> p.name().equals(value.toUpperCase(Locale.ROOT))).findFirst()
                .orElseThrow(() -> new BadInputException("t", "must be one of hour, day, week, month, year, all"));
    }
}
