package com.community.discussion.common;

import io.lettuce.core.ClientOptions;
import org.springframework.boot.data.redis.autoconfigure.LettuceClientOptionsBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class RedisConfig {

    /**
     * Redis is only a cache. With Lettuce's default behavior, a command sent while the connection is down is
     * BUFFERED until it times out, so a stopped Redis made every cache-eligible request wait the whole 200 ms command
     * timeout (measured: about 220 ms instead of about 12 ms). REJECT_COMMANDS fails them at once while Lettuce
     * reconnects in the background, and the caller falls back to MySQL. It does not help when Redis is frozen
     * rather than down (the connection looks alive), which still costs one command timeout.
     *
     * <p>A customizer is used, not a new ClientOptions bean, so Boot keeps the timeouts from application.yml.
     */
    @Bean
    LettuceClientOptionsBuilderCustomizer rejectCommandsWhileDisconnected() {
        return builder -> builder.disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS);
    }
}
