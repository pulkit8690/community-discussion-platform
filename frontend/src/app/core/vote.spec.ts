import { VoteValue } from '../api/api-types';
import { planVote, valueForClick, voteDelta } from './vote';

describe('vote rules (the server table, on the client)', () => {
  // from (0 = no vote), to, expected score delta: the same nine transitions the server implements
  const table: [number, VoteValue, number][] = [
    [0, 1, 1],
    [0, -1, -1],
    [0, 0, 0],
    [1, 1, 0],
    [-1, -1, 0],
    [1, -1, -2],
    [1, 0, -1],
    [-1, 1, 2],
    [-1, 0, 1],
  ];

  it.each(table)('voteDelta: %i -> %i moves the score by %i', (from, to, delta) => {
    expect(voteDelta(from, to)).toBe(delta);
  });

  // click on an arrow, from the current state: value sent and optimistic delta
  const clicks: [number | undefined, 1 | -1, VoteValue, number][] = [
    [0, 1, 1, 1], // up from nothing
    [0, -1, -1, -1], // down from nothing
    [undefined, 1, 1, 1], // anonymous-style missing myVote counts as nothing
    [1, 1, 0, -1], // clicking the active up arrow toggles it off
    [-1, -1, 0, 1], // clicking the active down arrow toggles it off
    [1, -1, -1, -2], // switching direction
    [-1, 1, 1, 2],
  ];

  it.each(clicks)('planVote(current %s, click %i) sends %i and moves the score by %i', (current, clicked, value, delta) => {
    expect(planVote(current, clicked)).toEqual({ value, scoreDelta: delta });
  });

  it('a click never sends anything but 1, -1 or 0, and toggling twice returns to the start', () => {
    for (const current of [0, 1, -1]) {
      for (const clicked of [1, -1] as const) {
        expect([1, -1, 0]).toContain(valueForClick(current, clicked));
      }
    }
    const first = planVote(0, 1);
    const second = planVote(first.value, 1);
    expect(first.scoreDelta + second.scoreDelta).toBe(0);
  });
});
