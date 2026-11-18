package com.community.discussion.answer;

import java.util.List;

/**
 * Body of {@code GET /api/search/answer}. {@code answer} is plain text (never HTML) and {@code sources} holds only the
 * posts the answer cites, numbered 1..n in order of first appearance. For every status but ANSWERED both are empty.
 */
public record AnswerResponse(AnswerStatus status, String answer, List<AnswerSource> sources, boolean cached, String model) {

    public static AnswerResponse answered(String answer, List<AnswerSource> sources, String model) {
        return new AnswerResponse(AnswerStatus.ANSWERED, answer, List.copyOf(sources), false, model);
    }

    public static AnswerResponse noAnswer(String model) {
        return new AnswerResponse(AnswerStatus.NO_ANSWER, null, List.of(), false, model);
    }

    public static AnswerResponse unavailable() {
        return new AnswerResponse(AnswerStatus.UNAVAILABLE, null, List.of(), false, null);
    }

    public static AnswerResponse disabled() {
        return new AnswerResponse(AnswerStatus.DISABLED, null, List.of(), false, null);
    }

    public AnswerResponse asCached() {
        return new AnswerResponse(status, answer, sources, true, model);
    }
}
