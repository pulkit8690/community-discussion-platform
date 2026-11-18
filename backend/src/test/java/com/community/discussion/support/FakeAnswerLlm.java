package com.community.discussion.support;

import com.community.discussion.answer.AnswerLlm;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;

/**
 * A stand-in for the language model: no network. It records every prompt it receives and answers with a scripted reply
 * (a function of the system and user prompt), or fails on demand.
 */
public class FakeAnswerLlm implements AnswerLlm {

    public record Call(String system, String user) {
    }

    public static final String MODEL = "fake-model";

    private final List<Call> calls = new CopyOnWriteArrayList<>();
    private volatile BiFunction<String, String, String> reply = (system, user) -> "NO_ANSWER";
    private volatile RuntimeException failure;
    private volatile long delayMillis;
    private final List<Duration> timeLimits = new CopyOnWriteArrayList<>();
    private volatile List<Object> sequence;
    private final AtomicInteger sequenceIndex = new AtomicInteger();

    public FakeAnswerLlm replyWith(String fixed) {
        this.reply = (system, user) -> fixed;
        return this;
    }

    public FakeAnswerLlm replyWith(BiFunction<String, String, String> script) {
        this.reply = script;
        return this;
    }

    public FakeAnswerLlm failWith(RuntimeException failure) {
        this.failure = failure;
        return this;
    }

    /**
     * One scripted outcome per call, in order; the last one repeats. Each element is either a String (the reply) or a
     * RuntimeException (thrown, as a failed call would be). Takes over from replyWith / failWith.
     */
    public FakeAnswerLlm replySequence(Object... outcomes) {
        this.sequence = List.of(outcomes);
        this.sequenceIndex.set(0);
        return this;
    }

    public FakeAnswerLlm delay(long millis) {
        this.delayMillis = millis;
        return this;
    }

    public void reset() {
        calls.clear();
        timeLimits.clear();
        sequence = null;
        sequenceIndex.set(0);
        reply = (system, user) -> "NO_ANSWER";
        failure = null;
        delayMillis = 0;
    }

    public int callCount() {
        return calls.size();
    }

    public List<Call> calls() {
        return new ArrayList<>(calls);
    }

    /** The explicit per-call time limits received (only the retry passes one). */
    public List<Duration> timeLimits() {
        return new ArrayList<>(timeLimits);
    }

    public Call lastCall() {
        return calls.getLast();
    }

    @Override
    public String complete(String systemPrompt, String userPrompt) {
        calls.add(new Call(systemPrompt, userPrompt));
        if (delayMillis > 0) {
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AnswerLlmException("interrupted", e);
            }
        }
        List<Object> scripted = sequence;
        if (scripted != null) {
            Object next = scripted.get(Math.min(sequenceIndex.getAndIncrement(), scripted.size() - 1));
            if (next instanceof RuntimeException e) {
                throw e;
            }
            return (String) next;
        }
        RuntimeException f = failure;
        if (f != null) {
            throw f;
        }
        return reply.apply(systemPrompt, userPrompt);
    }

    @Override
    public String complete(String systemPrompt, String userPrompt, Duration timeLimit) {
        timeLimits.add(timeLimit);
        return complete(systemPrompt, userPrompt);
    }

    @Override
    public String modelName() {
        return MODEL;
    }
}
