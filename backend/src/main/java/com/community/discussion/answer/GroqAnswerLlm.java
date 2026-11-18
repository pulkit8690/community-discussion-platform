package com.community.discussion.answer;

import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.List;

/** The model call through Spring AI's OpenAI-compatible chat model (pointed at Groq). No retries, no resilience: see {@link ResilientAnswerLlm}. */
final class GroqAnswerLlm implements AnswerLlm {

    private final ChatModel chatModel;
    private final String model;

    GroqAnswerLlm(ChatModel chatModel, String model) {
        this.chatModel = chatModel;
        this.model = model;
    }

    @Override
    public String complete(String systemPrompt, String userPrompt) {
        ChatResponse response;
        try {
            response = chatModel.call(new Prompt(List.of(new SystemMessage(systemPrompt), new UserMessage(userPrompt))));
        } catch (RuntimeException e) {
            // keep the type and the HTTP status; the message of an SDK exception never carries the key
            throw new AnswerLlmException("model call failed: " + e.getClass().getSimpleName() + ": " + e.getMessage(), e);
        }
        if (response == null || response.getResult() == null || response.getResult().getOutput() == null
                || response.getResult().getOutput().getText() == null || response.getResult().getOutput().getText().isBlank()) {
            throw new AnswerLlmException("model returned an empty reply", null);
        }
        return response.getResult().getOutput().getText();
    }

    @Override
    public String modelName() {
        return model;
    }
}
