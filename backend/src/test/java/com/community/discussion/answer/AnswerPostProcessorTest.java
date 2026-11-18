package com.community.discussion.answer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/** The model output is untrusted: NO_ANSWER detection, plain-text cleaning, and the citation rewrite. */
class AnswerPostProcessorTest {

    /** Posts 1..count were "sent"; post n has id 100 + n. */
    private static List<AnswerCandidate> sent(int count) {
        return IntStream.rangeClosed(1, count)
                .mapToObj(n -> new AnswerCandidate(n, 100 + n, "Title " + n, "c" + n, "user" + n, Instant.EPOCH, "body"))
                .toList();
    }

    private static Optional<AnswerPostProcessor.Processed> run(String raw, int count) {
        return AnswerPostProcessor.process(raw, sent(count));
    }

    private static List<Long> postIds(AnswerPostProcessor.Processed p) {
        return p.sources().stream().map(AnswerSource::postId).toList();
    }

    // ---- NO_ANSWER detection is tolerant ------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"NO_ANSWER", "  no_answer  ", "No_Answer.", "\"NO_ANSWER\"", "'NO_ANSWER'", "`NO_ANSWER`",
            "**NO_ANSWER**", "NO_ANSWER!", "“NO_ANSWER”.", "no answer", "No-Answer", "(NO_ANSWER)", "NO_ANSWER\n",
            "NO_ANSWER. The posts do not mention it.", "NO_ANSWER: nothing relevant", "", "   ", "\n"})
    void recognisesNoAnswerInItsVariants(String raw) {
        assertThat(AnswerPostProcessor.isNoAnswer(raw)).isTrue();
        assertThat(run(raw, 3)).isEmpty();
    }

    @Test
    void anAnswerThatMerelyMentionsTheWordsIsStillAnAnswer() {
        assertThat(AnswerPostProcessor.isNoAnswer("There is no answer key needed, just set the TTL [1].")).isFalse();
        assertThat(AnswerPostProcessor.isNoAnswer("Use NO_ANSWERS as the sentinel name [1].")).isFalse();
        assertThat(run("There is no answer key needed, just set the TTL [1].", 2)).isPresent();
    }

    @Test
    void nullIsNoAnswer() {
        assertThat(AnswerPostProcessor.isNoAnswer(null)).isTrue();
    }

    // ---- classify: a refusal is not the same as a missing citation (only the latter is retried) ----------------------

    private static AnswerPostProcessor.Kind kind(String raw, int count) {
        return AnswerPostProcessor.classify(raw, sent(count)).kind();
    }

    @Test
    void classifySeparatesGroundedRefusedAndUncitedReplies() {
        assertThat(kind("Use a TTL [1].", 2)).isEqualTo(AnswerPostProcessor.Kind.ANSWERED);
        assertThat(kind("NO_ANSWER", 2)).isEqualTo(AnswerPostProcessor.Kind.NO_ANSWER);
        assertThat(kind("\"No_Answer.\"", 2)).isEqualTo(AnswerPostProcessor.Kind.NO_ANSWER);
        assertThat(kind("<b>NO_ANSWER</b>", 2)).isEqualTo(AnswerPostProcessor.Kind.NO_ANSWER);
        assertThat(kind("", 2)).as("an empty reply is a refusal, not worth a retry").isEqualTo(AnswerPostProcessor.Kind.NO_ANSWER);
        assertThat(kind("Use a TTL and invalidate on write.", 2)).isEqualTo(AnswerPostProcessor.Kind.UNCITED);
        assertThat(kind("Only bad numbers [8] [0].", 2)).isEqualTo(AnswerPostProcessor.Kind.UNCITED);
        assertThat(kind("Looks cited [2].", 0)).as("no post was sent, so no number is valid").isEqualTo(AnswerPostProcessor.Kind.UNCITED);
        assertThat(kind("<script>alert(1)</script>", 2)).as("nothing citable left after cleaning").isEqualTo(AnswerPostProcessor.Kind.UNCITED);
        assertThat(kind("https://evil.example/login", 2)).isEqualTo(AnswerPostProcessor.Kind.UNCITED);
    }

    @Test
    void classifyAgreesWithProcessOnTheAnsweredCase() {
        var classified = AnswerPostProcessor.classify("Use a TTL [2]. Then more [1].", sent(2));
        assertThat(classified.kind()).isEqualTo(AnswerPostProcessor.Kind.ANSWERED);
        assertThat(classified.processed()).isEqualTo(run("Use a TTL [2]. Then more [1].", 2).orElseThrow());
        assertThat(AnswerPostProcessor.classify("NO_ANSWER", sent(2)).processed()).isNull();
    }

    // ---- citations: validate, drop, renumber --------------------------------------------------------------------

    @Test
    void validCitationsKeepTheirTextAndMapToTheirPosts() {
        var p = run("Cache with a short TTL [1] and invalidate on write [2].", 3).orElseThrow();
        assertThat(p.answer()).isEqualTo("Cache with a short TTL [1] and invalidate on write [2].");
        assertThat(postIds(p)).containsExactly(101L, 102L);
        assertThat(p.sources()).extracting(AnswerSource::n).containsExactly(1, 2);
    }

    @Test
    void renumbersByFirstAppearanceAndReturnsOnlyCitedSources() {
        var p = run("Use a TTL [3]. Also invalidate on write [1]. Again the TTL [3].", 4).orElseThrow();
        assertThat(p.answer()).isEqualTo("Use a TTL [1]. Also invalidate on write [2]. Again the TTL [1].");
        assertThat(postIds(p)).containsExactly(103L, 101L); // post 2 and 4 were sent but not cited
        assertThat(p.sources()).extracting(AnswerSource::n).containsExactly(1, 2);
    }

    @Test
    void dropsCitationsThatNameNoSentPost() {
        var p = run("Fact one [1]. Fact two [7]. Fact three [0]. Fact four [2].", 2).orElseThrow();
        assertThat(p.answer()).isEqualTo("Fact one [1]. Fact two. Fact three. Fact four [2].");
        assertThat(postIds(p)).containsExactly(101L, 102L);
    }

    @Test
    void anInvalidCitationNextToAValidOneLeavesNoGapOrStrayPunctuation() {
        assertThat(run("A claim [1] [9].", 2).orElseThrow().answer()).isEqualTo("A claim [1].");
        assertThat(run("A claim [9], then more [1].", 2).orElseThrow().answer()).isEqualTo("A claim, then more [1].");
        assertThat(run("A claim [9] continues [1].", 2).orElseThrow().answer()).isEqualTo("A claim continues [1].");
    }

    @Test
    void handlesGroupedAndAdjacentMarkers() {
        assertThat(run("Both agree [1][2].", 2).orElseThrow().answer()).isEqualTo("Both agree [1][2].");
        assertThat(run("Both agree [1, 2].", 2).orElseThrow().answer()).isEqualTo("Both agree [1][2].");
        assertThat(run("Both agree [2,1].", 2).orElseThrow().answer()).isEqualTo("Both agree [1][2]."); // 2 appeared first
        assertThat(run("Both agree [ 1 ; 2 ].", 2).orElseThrow().answer()).isEqualTo("Both agree [1][2].");
    }

    @Test
    void aGroupKeepsOnlyItsValidNumbersAndDeduplicates() {
        var p = run("Mixed [1, 9, 1, 2].", 2).orElseThrow();
        assertThat(p.answer()).isEqualTo("Mixed [1][2].");
        assertThat(postIds(p)).containsExactly(101L, 102L);
    }

    @Test
    void rejectsRangesHugeAndZeroNumbers() {
        assertThat(run("Range [1-2] and one [1].", 2).orElseThrow().answer()).isEqualTo("Range and one [1].");
        assertThat(run("En dash [1–2] and one [2].", 2).orElseThrow().answer()).isEqualTo("En dash and one [1].");
        assertThat(run("Huge [99999999999999999999] and one [1].", 2).orElseThrow().answer()).isEqualTo("Huge and one [1].");
        assertThat(run("Zero [0] and one [1].", 2).orElseThrow().answer()).isEqualTo("Zero and one [1].");
        assertThat(run("Leading zeros [01] resolve to one [1].", 2).orElseThrow().sources()).hasSize(1);
    }

    @Test
    void textBracketsThatAreNotNumbersAreLeftAlone() {
        var p = run("Use arr[i] and [note] here [1].", 1).orElseThrow();
        assertThat(p.answer()).isEqualTo("Use arr[i] and [note] here [1].");
    }

    @Test
    void anAnswerWithNoValidCitationIsNoAnswer() {
        assertThat(run("The posts say to use a TTL.", 3)).isEmpty();
        assertThat(run("Only bad ones [8] [0] [4].", 3)).isEmpty();
        assertThat(run("Looks cited [2].", 0)).isEmpty();
    }

    @Test
    void sourcesCarryTheOriginalPostData() {
        var p = run("Answer [2].", 3).orElseThrow();
        assertThat(p.sources()).containsExactly(new AnswerSource(1, 102, "Title 2", "c2", "user2", Instant.EPOCH));
    }

    // ---- plain text only: HTML and URLs are stripped --------------------------------------------------------------

    @Test
    void stripsUrlsInAllTheirForms() {
        String raw = "See https://evil.example/a?b=1 [1] and http://x.io, plus www.evil.example/path and "
                + "[docs](https://evil.example/docs) or [a](javascript:alert(1)) and ftp://h/f.";
        String text = AnswerPostProcessor.sanitize(raw);
        assertThat(text).doesNotContain("http").doesNotContain("www.").doesNotContain("ftp:").doesNotContain("javascript")
                .doesNotContain("evil").contains("[1]").contains("docs");
    }

    @Test
    void stripsDangerousSchemesButNotOrdinaryWordsWithAColon() {
        assertThat(AnswerPostProcessor.sanitize("Click data:text/html;base64,AAA now")).doesNotContain("data:text");
        assertThat(AnswerPostProcessor.sanitize("The data: it is stored in Redis [1]")).contains("The data: it is stored");
    }

    @Test
    void aMarkdownLinkWithNestedParenthesesIsRemovedWhole() {
        assertThat(AnswerPostProcessor.sanitize("See [docs](javascript:alert(1)) now.")).isEqualTo("See docs now.");
        assertThat(AnswerPostProcessor.sanitize("See [wiki](/wiki/Foo_(bar)) now.")).isEqualTo("See wiki now.");
        assertThat(AnswerPostProcessor.sanitize("A [1] (see above) stays.")).isEqualTo("A [1] (see above) stays.");
    }

    @Test
    void aUrlGluedToAMarkerDoesNotEatTheMarker() {
        var p = run("Read https://evil.example/x[1] for details.", 1).orElseThrow();
        assertThat(p.answer()).doesNotContain("evil").contains("[1]");
    }

    @Test
    void stripsHtml() {
        String raw = "Use a TTL <b>always</b> [1]<script>alert(1)</script> <img src=x onerror=alert(1)> <!-- hidden -->done.";
        var p = run(raw, 1).orElseThrow();
        assertThat(p.answer()).isEqualTo("Use a TTL always [1] done.");
    }

    @Test
    void stripsEscapedHtmlTheModelEchoesBack() {
        // The prompt escapes < and >, so a model may echo them as entities; they must not come out as tags either.
        var p = run("Use &lt;b&gt;TTL&lt;/b&gt; &lt;script&gt;alert(1)&lt;/script&gt; [1] &amp; invalidate.", 1).orElseThrow();
        assertThat(p.answer()).isEqualTo("Use TTL [1] & invalidate.");
    }

    @Test
    void stripsAnUnterminatedTagAndMarkdownEmphasis() {
        var p = run("Use **TTL** and `expire` [1] <a href=\"http://evil", 1).orElseThrow();
        assertThat(p.answer()).isEqualTo("Use TTL and expire [1]");
    }

    @Test
    void aReplyThatIsOnlyMarkupIsNoAnswer() {
        assertThat(run("<script>alert(1)</script>", 1)).isEmpty();
        assertThat(run("https://evil.example [1]", 1).orElseThrow().answer()).isEqualTo("[1]");
    }

    @Test
    void aLessThanSignInOrdinaryTextSurvives() {
        assertThat(run("A TTL of 5 < 10 minutes works [1].", 1).orElseThrow().answer()).isEqualTo("A TTL of 5 < 10 minutes works [1].");
    }
}
