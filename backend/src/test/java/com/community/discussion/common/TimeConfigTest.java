package com.community.discussion.common;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class TimeConfigTest {

    private final Clock clock = new TimeConfig().clock();

    @Test
    void theAppClockIsUtc() {
        assertThat(clock.getZone()).isEqualTo(ZoneOffset.UTC);
    }

    /** DATETIME(3) holds milliseconds and MySQL rounds anything finer, so the clock must never hand out finer values. */
    @Test
    void theAppClockNeverReturnsSubMillisecondPrecision() {
        for (int i = 0; i < 1_000; i++) {
            assertThat(clock.instant().getNano() % 1_000_000).isZero();
        }
    }
}
