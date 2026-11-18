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
    ALL(null);

    private final Duration length;

    FeedPeriod(Duration length) {
        this.length = length;
    }

    /** The oldest created_at inside the period, or null for ALL. */
    public Instant start(Instant now) {
        return length == null ? null : now.minus(length);
    }

    public static FeedPeriod parse(String value) {
        return Arrays.stream(values()).filter(p -> p.name().equals(value.toUpperCase(Locale.ROOT))).findFirst()
                .orElseThrow(() -> new BadInputException("t", "must be one of hour, day, week, month, year, all"));
    }
}
