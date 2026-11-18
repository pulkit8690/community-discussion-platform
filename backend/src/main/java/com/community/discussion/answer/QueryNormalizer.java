package com.community.discussion.answer;

import java.text.Normalizer;
import java.util.Locale;

/** Normalises a query for the cache key: NFKC, lower case, trimmed, runs of whitespace collapsed to one space. */
final class QueryNormalizer {

    private QueryNormalizer() {
    }

    static String normalize(String query) {
        String folded = Normalizer.normalize(query, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        return folded.strip().replaceAll("\\s+", " ");
    }
}
