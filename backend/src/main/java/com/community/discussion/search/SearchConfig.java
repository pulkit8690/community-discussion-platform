package com.community.discussion.search;

import com.community.discussion.indexing.ConditionalOnIndexing;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.timelimiter.TimeLimiter;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(SearchProperties.class)
class SearchConfig {

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnIndexing
    static class VectorPath {

        /** Named `search-embedding`, separate from the consumer `embedding-indexer`: failed index writes never trip query traffic. */
        @Bean
        CircuitBreaker searchEmbeddingBreaker(SearchProperties properties) {
            SearchProperties.EmbeddingBreaker b = properties.embeddingBreaker();
            return CircuitBreaker.of("search-embedding", CircuitBreakerConfig.custom()
                    .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                    .slidingWindowSize(b.windowSize())
                    .minimumNumberOfCalls(b.minimumCalls())
                    .failureRateThreshold(b.failureRatePercent())
                    .waitDurationInOpenState(b.waitInOpenState())
                    .automaticTransitionFromOpenToHalfOpenEnabled(true)
                    .permittedNumberOfCallsInHalfOpenState(1)
                    .build());
        }

        @Bean
        TimeLimiter searchEmbeddingTimeLimiter(SearchProperties properties) {
            return TimeLimiter.of("search-embedding", TimeLimiterConfig.custom()
                    .timeoutDuration(properties.embeddingBreaker().callTimeout())
                    .cancelRunningFuture(true)
                    .build());
        }
    }
}
