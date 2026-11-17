package com.community.discussion.common;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.ZoneOffset;

/**
 * One UTC clock for the whole app. Anything that needs "now" takes this bean, so tests can
 * substitute a fixed clock (the hot-ordering test binds :now from it instead of sleeping).
 *
 * It ticks in whole milliseconds on purpose: the database columns are DATETIME(3), and MySQL ROUNDS
 * extra fractional digits on insert. With a nanosecond clock a response could say ...950750400Z while
 * the stored (and later re-read) value is ...951Z.
 */
@Configuration(proxyBeanMethods = false)
public class TimeConfig {

    @Bean
    Clock clock() {
        return Clock.tickMillis(ZoneOffset.UTC);
    }
}
