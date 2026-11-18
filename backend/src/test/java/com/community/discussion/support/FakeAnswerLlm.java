package com.community.discussion.support;

import com.community.discussion.answer.AnswerLlm;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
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

    public FakeAnswerLlm delay(long millis) {
        this.delayMillis = millis;
        return this;
    }

    public void reset() {
        calls.clear();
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
        RuntimeException f = failure;
        if (f != null) {
            throw f;
        }
        return reply.apply(systemPrompt, userPrompt);
    }

    @Override
    public String modelName() {
        return MODEL;
    }
}
