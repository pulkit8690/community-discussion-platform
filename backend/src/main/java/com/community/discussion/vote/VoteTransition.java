package com.community.discussion.vote;

/**
 * The vote state machine as a pure function. "From" is the stored vote (1 or -1) or {@code null} for no row;
 * "to" is the desired state (1, -1 or 0, where 0 means no vote).
 *
 * <pre>
 *   from  to   action   delta
 *   none   1   INSERT     +1
 *   none  -1   INSERT     -1
 *   none   0   NONE        0
 *    1     1   NONE        0
 *   -1    -1   NONE        0
 *    1    -1   UPDATE     -2
 *    1     0   DELETE     -1
 *   -1     1   UPDATE     +2
 *   -1     0   DELETE     +1
 * </pre>
 * The delta is always (new effective value) - (old effective value), so it is applied with one atomic
 * {@code score = score + delta} and never computed from a score read in Java.
 */
public record VoteTransition(Action action, int delta) {

    public enum Action { NONE, INSERT, UPDATE, DELETE }

    public static VoteTransition of(Integer from, int to) {
        int old = from == null ? 0 : from;
        if (old < -1 || old > 1 || to < -1 || to > 1) {
            throw new IllegalArgumentException("votes are 1, -1 or (for no vote) 0");
        }
        if (old == to) {
            return new VoteTransition(Action.NONE, 0);
        }
        Action action = to == 0 ? Action.DELETE : (from == null ? Action.INSERT : Action.UPDATE);
        return new VoteTransition(action, to - old);
    }
}
