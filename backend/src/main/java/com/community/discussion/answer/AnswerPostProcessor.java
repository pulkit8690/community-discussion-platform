package com.community.discussion.answer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns the raw model text into the answer we are willing to show, or nothing. The model is not trusted:
 * <ol>
 *   <li>a tolerant "NO_ANSWER" check (case, quotes, trailing punctuation);</li>
 *   <li>{@link #sanitize}: no HTML, no URLs, no markdown links or emphasis (the text is shown as plain text);</li>
 *   <li>citations: every {@code [n]} must name a post that was really sent. Invalid numbers are dropped, valid ones are
 *       renumbered 1..k in order of first appearance and the text is rewritten to match, and only the cited posts become
 *       sources. An answer left with no valid citation is ungrounded, so it counts as "no answer".</li>
 * </ol>
 */
final class AnswerPostProcessor {

    record Processed(String answer, List<AnswerSource> sources) {
    }

    /**
     * What a model reply turned out to be. {@code NO_ANSWER}: the model said the posts do not contain the answer (a genuine
     * refusal, never retried). {@code UNCITED}: it did say something, but nothing citable survived (no valid [n], or only
     * markup/links): that is the case worth one retry. {@code ANSWERED}: a grounded answer.
     */
    enum Kind { ANSWERED, NO_ANSWER, UNCITED }

    record Classified(Kind kind, Processed processed) {
        static Classified of(Kind kind) {
            return new Classified(kind, null);
        }
    }

    private static final String EDGE = "[\\s\"'`*_.!:,;()\\[\\]\\u201C\\u201D\\u2018\\u2019\\u00AB\\u00BB-]*";
    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
    /** The whole reply is just the marker: "NO_ANSWER", "no answer.", "\"No_Answer\"". */
    private static final Pattern NO_ANSWER_ONLY = Pattern.compile("^" + EDGE + "no[\\s_-]*answer" + EDGE + "$", FLAGS);
    /** The reply starts with the exact marker and then explains: "NO_ANSWER. The posts do not mention it". */
    private static final Pattern NO_ANSWER_LEAD = Pattern.compile("^" + EDGE + "no_answer(?![\\p{L}\\p{N}])", FLAGS);

    /** A bracketed group of digits: [1], [12], [1, 2], [1;2], [1-3]. Anything with a range is rejected as a whole. */
    private static final Pattern CITATION_GROUP = Pattern.compile("\\[\\s*(\\d[\\d\\s,;\\-\\u2013]*?)\\s*]");
    private static final int MAX_DIGITS = 6;

    private static final Pattern HTML_COMMENT = Pattern.compile("(?s)<!--.*?(-->|$)");
    private static final Pattern HTML_BLOCK = Pattern.compile("(?is)<(script|style|iframe|object)\\b.*?(</\\1\\s*>|$)");
    private static final Pattern HTML_TAG = Pattern.compile("(?s)</?[a-zA-Z][^>]*>|<![^>]*>|<\\?[^>]*>");
    private static final Pattern HTML_UNTERMINATED = Pattern.compile("(?s)</?[a-zA-Z!][^>]*$");
    private static final Pattern MARKDOWN_LINK = Pattern.compile("\\[([^\\]]*)]\\(\\s*(?:[^()\\s]|\\([^()\\s]*\\))*\\s*\\)");
    private static final Pattern URL = Pattern.compile(
            "(?i)\\b(?:https?|ftp|file)://[^\\s\\[\\]]+|\\bwww\\.[^\\s\\[\\]]+|\\b(?:javascript|vbscript|data):[^\\s\\[\\]]+");

    private AnswerPostProcessor() {
    }

    static boolean isNoAnswer(String raw) {
        if (raw == null || raw.isBlank()) {
            return true; // an empty reply has no answer in it
        }
        String text = raw.strip();
        return NO_ANSWER_ONLY.matcher(text).matches() || NO_ANSWER_LEAD.matcher(text).find();
    }

    /** Empty means: show "no answer" (the model said so, the text was empty after cleaning, or no citation survived). */
    static Optional<Processed> process(String raw, List<AnswerCandidate> sent) {
        Classified result = classify(raw, sent);
        return result.kind() == Kind.ANSWERED ? Optional.of(result.processed()) : Optional.empty();
    }

    /** Same work as {@link #process}, but says which kind of "nothing" it was, so a caller can tell a refusal from a missing citation. */
    static Classified classify(String raw, List<AnswerCandidate> sent) {
        if (isNoAnswer(raw)) {
            return Classified.of(Kind.NO_ANSWER);
        }
        String text = sanitize(raw);
        if (text.isBlank()) {
            return Classified.of(Kind.UNCITED); // only markup or links: said something, nothing citable left
        }
        if (isNoAnswer(text)) {
            return Classified.of(Kind.NO_ANSWER); // e.g. "<b>NO_ANSWER</b>"
        }
        Map<Integer, AnswerCandidate> byNumber = new LinkedHashMap<>();
        sent.forEach(c -> byNumber.put(c.n(), c));

        // Pass 1: the new number of every valid original number, in order of first appearance.
        Map<Integer, Integer> renumber = new LinkedHashMap<>();
        Matcher scan = CITATION_GROUP.matcher(text);
        while (scan.find()) {
            for (int original : validNumbers(scan.group(1), byNumber)) {
                renumber.computeIfAbsent(original, k -> renumber.size() + 1);
            }
        }
        if (renumber.isEmpty()) {
            return Classified.of(Kind.UNCITED);
        }

        // Pass 2: rewrite each group with the new numbers; a group with nothing valid disappears.
        StringBuilder out = new StringBuilder();
        Matcher rewrite = CITATION_GROUP.matcher(text);
        while (rewrite.find()) {
            StringBuilder group = new StringBuilder();
            Set<Integer> done = new LinkedHashSet<>();
            for (int original : validNumbers(rewrite.group(1), byNumber)) {
                if (done.add(renumber.get(original))) {
                    group.append('[').append(renumber.get(original)).append(']');
                }
            }
            rewrite.appendReplacement(out, Matcher.quoteReplacement(group.toString()));
        }
        rewrite.appendTail(out);

        List<AnswerSource> sources = new ArrayList<>();
        renumber.forEach((original, renumbered) -> sources.add(byNumber.get(original).toSource(renumbered)));
        return new Classified(Kind.ANSWERED, new Processed(tidy(out.toString()), sources));
    }

    /** The original numbers in a group that name a sent post, in order; a malformed group (a range, a huge number) yields none. */
    private static List<Integer> validNumbers(String group, Map<Integer, AnswerCandidate> byNumber) {
        if (group.indexOf('-') >= 0 || group.indexOf('–') >= 0) {
            return List.of();
        }
        List<Integer> valid = new ArrayList<>();
        for (String token : group.trim().split("[\\s,;]+")) {
            if (token.isEmpty() || token.length() > MAX_DIGITS) {
                continue;
            }
            int number = Integer.parseInt(token);
            if (byNumber.containsKey(number)) {
                valid.add(number);
            }
        }
        return valid;
    }

    /** Plain text only: HTML, URLs, markdown links and emphasis are removed; the [n] markers are left alone. */
    static String sanitize(String raw) {
        String text = raw.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&");
        text = HTML_COMMENT.matcher(text).replaceAll("");
        text = HTML_BLOCK.matcher(text).replaceAll("");
        text = HTML_TAG.matcher(text).replaceAll("");
        text = HTML_UNTERMINATED.matcher(text).replaceAll("");
        text = MARKDOWN_LINK.matcher(text).replaceAll("$1");
        text = URL.matcher(text).replaceAll("");
        text = text.replace("**", "").replace("__", "").replace("`", "");
        return tidy(text);
    }

    /** Collapses the gaps that removals leave: repeated spaces, a space before punctuation, runs of blank lines. */
    private static String tidy(String text) {
        return text.replaceAll("[ \\t]{2,}", " ")
                .replaceAll("[ \\t]+([.,;:!?])", "$1")
                .replaceAll("[ \\t]*\\n[ \\t]*", "\n")
                .replaceAll("\\n{3,}", "\n\n")
                .strip();
    }
}
