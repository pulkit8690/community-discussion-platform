package com.community.discussion.auth;

import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

class EmailsTest {

    @Test
    void trimsAndLowercases() {
        assertThat(Emails.normalize("  Mixed.Case@Example.COM \t")).isEqualTo("mixed.case@example.com");
    }

    @Test
    void nullStaysNull() {
        assertThat(Emails.normalize(null)).isNull();
    }

    /** In a Turkish locale "I".toLowerCase() is a dotless "ı"; Locale.ROOT keeps the result stable. */
    @Test
    void doesNotDependOnTheDefaultLocale() {
        Locale original = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            assertThat(Emails.normalize("INFO@EXAMPLE.COM")).isEqualTo("info@example.com");
        } finally {
            Locale.setDefault(original);
        }
    }
}
