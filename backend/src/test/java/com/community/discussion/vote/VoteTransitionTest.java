package com.community.discussion.vote;

import com.community.discussion.vote.VoteTransition.Action;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The 9-case transition table, as a pure function (no database). "none" means there is no vote row. */
class VoteTransitionTest {

    @ParameterizedTest(name = "{0} -> {1}: {2}, delta {3}")
    @CsvSource({
            "none, 1,  INSERT,  1",
            "none, -1, INSERT, -1",
            "none, 0,  NONE,    0",
            "1,    1,  NONE,    0",
            "-1,   -1, NONE,    0",
            "1,    -1, UPDATE, -2",
            "1,    0,  DELETE, -1",
            "-1,   1,  UPDATE,  2",
            "-1,   0,  DELETE,  1"
    })
    void theNineTransitions(String from, int to, Action action, int delta) {
        Integer stored = "none".equals(from) ? null : Integer.valueOf(from);

        VoteTransition t = VoteTransition.of(stored, to);

        assertThat(t.action()).isEqualTo(action);
        assertThat(t.delta()).isEqualTo(delta);
    }

    @Test
    void valuesOutsideTheStateMachineAreRejected() {
        assertThatThrownBy(() -> VoteTransition.of(null, 2)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> VoteTransition.of(null, -2)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> VoteTransition.of(5, 1)).isInstanceOf(IllegalArgumentException.class);
    }
}
