package com.community.discussion.answer;

import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.List;

/**
 * Asks the model and judges its reply, with ONE retry for a reply that said something but cited nothing.
 *
 * <p>The rules, in order:
 * <ol>
 *   <li>The first call fails (HTTP error, timeout, open breaker): {@code UNAVAILABLE}. Never retried: a model that just failed is
 *       not asked again in the same request.</li>
 *   <li>The reply is a genuine {@code NO_ANSWER}: {@code NO_ANSWER}, <b>not</b> retried (the model decided; asking again would
 *       only buy a second opinion).</li>
 *   <li>The reply is grounded (at least one valid citation): {@code ANSWERED}.</li>
 *   <li>The reply is <i>uncited</i> (it said something, but no valid {@code [n]} survived): ask once more, with
 *       {@link AnswerPrompt#RETRY_INSTRUCTION} appended to the user message. The retry gets only what is left of the overall
 *       {@code answer.timeout} budget (and none at all when under {@link #MIN_RETRY_BUDGET} is left). It goes through the same
 *       breaker as every other call, by its transport outcome: a reply that merely lacks a citation is not a failure of the
 *       dependency. If the retry call itself fails, the result is {@code UNAVAILABLE}.</li>
 *   <li>Still uncited after the retry: {@code NO_ANSWER}, but cached for only {@link #SHORT_CACHE_TTL}, because the model's own
 *       answer was probably fine and one slip should not hide it for the full TTL. The same short TTL applies to any
 *       {@code NO_ANSWER} that came out of a retry (the model wavered between the two replies).</li>
 * </ol>
 *
 * <p>Rate limiting is not here: it is charged once per HTTP request in the controller, so a retry never costs the caller a
 * second request of their per-minute budget.
 */
final class AnswerGenerator {

    private static final Logger log = LoggerFactory.getLogger(AnswerGenerator.class);

    /** How long an outcome that went through the retry and ended as NO_ANSWER is cached (instead of {@code answer.cache-ttl}). */
    static final Duration SHORT_CACHE_TTL = Duration.ofSeconds(30);
    /** Not worth starting a second call with less than this left of the budget. */
    static final Duration MIN_RETRY_BUDGET = Duration.ofSeconds(1);

    /** {@code cacheTtl} null means "the normal {@code answer.cache-ttl}". UNAVAILABLE results are never cached by the caller. */
    record Result(AnswerResponse response, Duration cacheTtl) {
    }

    private final AnswerProperties properties;
    private final MeterRegistry meters;

    AnswerGenerator(AnswerProperties properties, MeterRegistry meters) {
        this.properties = properties;
        this.meters = meters;
    }

    Result generate(String query, List<AnswerCandidate> posts, AnswerLlm model) {
        AnswerPrompt.Built prompt = AnswerPrompt.build(query, posts, properties.maxBodyChars());
        long started = System.nanoTime();

        String firstReply;
        try {
            firstReply = model.complete(prompt.system(), prompt.user());
        } catch (RuntimeException e) {
            log.warn("answer: the model call failed ({})", e.toString());
            return new Result(AnswerResponse.unavailable(), null); // never retried
        }
        AnswerPostProcessor.Classified first = AnswerPostProcessor.classify(firstReply, posts);
        if (first.kind() != AnswerPostProcessor.Kind.UNCITED) {
            return finish(first, model, null); // ANSWERED, or a genuine NO_ANSWER at the normal TTL: no retry
        }

        Duration remaining = properties.timeout().minus(Duration.ofNanos(System.nanoTime() - started));
        if (remaining.compareTo(MIN_RETRY_BUDGET) < 0) {
            count("skipped_no_budget");
            log.info("answer: uncited reply and no time left for a retry ({} ms of the budget)", remaining.toMillis());
            return new Result(AnswerResponse.noAnswer(model.modelName()), SHORT_CACHE_TTL);
        }
        log.info("answer: uncited reply, retrying once with {} ms of the budget left", remaining.toMillis());
        String secondReply;
        try {
            secondReply = model.complete(prompt.system(), AnswerPrompt.retryUser(prompt.user()), remaining);
        } catch (RuntimeException e) {
            count("failed");
            log.warn("answer: the retry call failed ({})", e.toString());
            return new Result(AnswerResponse.unavailable(), null);
        }
        AnswerPostProcessor.Classified second = AnswerPostProcessor.classify(secondReply, posts);
        count(switch (second.kind()) {
            case ANSWERED -> "answered";
            case NO_ANSWER -> "refused";
            case UNCITED -> "still_uncited";
        });
        return finish(second, model, SHORT_CACHE_TTL);
    }

    /** ANSWERED keeps the normal TTL; a NO_ANSWER (or a reply still uncited) gets {@code noAnswerTtl}. */
    private static Result finish(AnswerPostProcessor.Classified c, AnswerLlm model, Duration noAnswerTtl) {
        if (c.kind() == AnswerPostProcessor.Kind.ANSWERED) {
            return new Result(AnswerResponse.answered(c.processed().answer(), c.processed().sources(), model.modelName()), null);
        }
        return new Result(AnswerResponse.noAnswer(model.modelName()), noAnswerTtl);
    }

    private void count(String result) {
        meters.counter("answer_retry", "result", result).increment();
    }
}
