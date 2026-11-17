package com.community.discussion.support;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

/**
 * A UTC clock tests can move. Until a test calls {@link #set} it follows real time, so tests that do not
 * care about time are unaffected. The app's JWT issuing and expiry check both read this one clock.
 */
public class MutableClock extends Clock {

    private volatile Instant fixed; // null = follow the real clock

    public void set(Instant instant) {
        this.fixed = instant;
    }

    public void advance(Duration duration) {
        this.fixed = instant().plus(duration);
    }

    public void reset() {
        this.fixed = null;
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        if (!ZoneOffset.UTC.equals(zone)) {
            throw new UnsupportedOperationException("MutableClock is always UTC");
        }
        return this;
    }

    @Override
    public Instant instant() {
        Instant f = fixed;
        // millisecond precision when following real time, same as the app's own clock (see TimeConfig)
        return f != null ? f : Instant.now().truncatedTo(ChronoUnit.MILLIS);
    }
}
