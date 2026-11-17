package com.community.discussion.common;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * One UTC clock for the whole app. Anything that needs "now" takes this bean, so tests can
 * substitute a fixed clock (the hot-ordering test binds :now from it instead of sleeping).
 */
@Configuration(proxyBeanMethods = false)
public class TimeConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
