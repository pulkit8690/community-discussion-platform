import { VoteValue } from '../api/api-types';

/**
 * The vote rules on the client, as pure functions, mirroring the server's 9-row transition table
 * (none/1/-1 -> 1/-1/0). "none" and 0 are the same thing here: no vote.
 *
 *   from  to   score delta        from  to   score delta
 *    0     1     +1                 1    -1     -2
 *    0    -1     -1                 1     0     -1
 *    0     0      0                -1     1     +2
 *    1     1      0                -1     0     +1
 *   -1    -1      0
 */

/** How much the score moves when a vote changes from `from` to `to`: always new minus old. */
export function voteDelta(from: number, to: VoteValue): number {
  return to - from;
}

/** What a click on the up (1) or down (-1) arrow asks for: clicking the active direction removes the vote (0). */
export function valueForClick(current: number, clicked: 1 | -1): VoteValue {
  return current === clicked ? 0 : clicked;
}

export interface VotePlan {
  /** The value to send to the server. */
  value: VoteValue;
  /** The optimistic change to the displayed score. */
  scoreDelta: number;
}

/** Click -> {value to send, optimistic score delta}: the one place that decides both. */
export function planVote(current: number | undefined, clicked: 1 | -1): VotePlan {
  const from = current ?? 0;
  const value = valueForClick(from, clicked);
  return { value, scoreDelta: voteDelta(from, value) };
}
