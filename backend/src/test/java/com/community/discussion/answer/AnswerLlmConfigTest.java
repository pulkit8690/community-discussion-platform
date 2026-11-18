package com.community.discussion.answer;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/** The real model client exists only when the flag is on and both a key and a model are set. */
class AnswerLlmConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(AnswerConfig.class, AnswerLlmConfig.class);

    @Test
    void noClientByDefault() {
        runner.run(context -> assertThat(context).doesNotHaveBean(AnswerLlm.class));
    }

    @Test
    void noClientWhenEnabledButNoKeyAndTheAppStillStarts() {
        runner.withPropertyValues("answer.enabled=true", "answer.llm.model=m")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(AnswerLlm.class);
                });
    }

    @Test
    void noClientWhenEnabledButNoModel() {
        runner.withPropertyValues("answer.enabled=true", "answer.llm.api-key=k")
                .run(context -> assertThat(context).doesNotHaveBean(AnswerLlm.class));
    }

    @Test
    void noClientWhenAKeyIsSetButTheFlagIsOff() {
        runner.withPropertyValues("answer.llm.api-key=k", "answer.llm.model=m")
                .run(context -> assertThat(context).doesNotHaveBean(AnswerLlm.class));
    }

    @Test
    void theClientIsBuiltWhenEnabledWithAKeyAndAModel() {
        runner.withPropertyValues("answer.enabled=true", "answer.llm.api-key=k", "answer.llm.model=some-model")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    AnswerLlm llm = context.getBean(AnswerLlm.class);
                    assertThat(llm).isInstanceOf(ResilientAnswerLlm.class);
                    assertThat(llm.modelName()).isEqualTo("some-model");
                });
    }
}
