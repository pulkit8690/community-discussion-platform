package com.community.discussion.answer;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class QueryNormalizerTest {

    @Test
    void lowerCasesTrimsAndCollapsesWhitespace() {
        assertThat(QueryNormalizer.normalize("  How   do I\tCache\n a Feed ")).isEqualTo("how do i cache a feed");
    }

    @Test
    void foldsCompatibilityCharacters() {
        assertThat(QueryNormalizer.normalize("Ｈｅｌｌｏ")).isEqualTo("hello"); // full-width
        assertThat(QueryNormalizer.normalize("Ångström")).isEqualTo(QueryNormalizer.normalize("Ångström"));
    }

    @Test
    void sameQuestionDifferentSpellingGivesTheSameKey() {
        assertThat(QueryNormalizer.normalize("Redis  TTL?")).isEqualTo(QueryNormalizer.normalize("redis ttl?"));
    }
}
