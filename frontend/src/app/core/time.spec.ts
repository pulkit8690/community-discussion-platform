import { absoluteTime, relativeTime } from './time';

describe('relativeTime', () => {
  const now = Date.parse('2026-06-01T12:00:00Z');
  const ago = (seconds: number) => new Date(now - seconds * 1000).toISOString();

  it('says just now, minutes, hours, days and months', () => {
    expect(relativeTime(ago(10), now)).toBe('just now');
    expect(relativeTime(ago(5 * 60), now)).toBe('5 minutes ago');
    expect(relativeTime(ago(3 * 3600), now)).toBe('3 hours ago');
    expect(relativeTime(ago(86_400), now)).toBe('yesterday');
    expect(relativeTime(ago(3 * 86_400), now)).toBe('3 days ago');
    expect(relativeTime(ago(90 * 86_400), now)).toBe('3 months ago');
  });

  it('copes with a future timestamp and a bad one', () => {
    expect(relativeTime(new Date(now + 2 * 3600 * 1000).toISOString(), now)).toBe('in 2 hours');
    expect(relativeTime('not a date', now)).toBe('');
    expect(absoluteTime('not a date')).toBe('');
    expect(absoluteTime('2026-06-01T12:00:00Z')).toContain('2026');
  });
});
