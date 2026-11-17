const RELATIVE = new Intl.RelativeTimeFormat('en', { numeric: 'auto' });
const ABSOLUTE = new Intl.DateTimeFormat('en', { dateStyle: 'medium', timeStyle: 'short' });

const MINUTE = 60;
const HOUR = 3600;
const DAY = 86_400;

/** "just now", "5 minutes ago", "yesterday", "3 months ago" for an ISO timestamp; `nowMs` is injectable for tests. */
export function relativeTime(iso: string, nowMs: number = Date.now()): string {
  const then = Date.parse(iso);
  if (Number.isNaN(then)) {
    return '';
  }
  const seconds = Math.round((then - nowMs) / 1000); // negative = in the past
  const abs = Math.abs(seconds);
  if (abs < 45) {
    return 'just now';
  }
  if (abs < HOUR) {
    return RELATIVE.format(Math.round(seconds / MINUTE), 'minute');
  }
  if (abs < DAY) {
    return RELATIVE.format(Math.round(seconds / HOUR), 'hour');
  }
  if (abs < 30 * DAY) {
    return RELATIVE.format(Math.round(seconds / DAY), 'day');
  }
  if (abs < 365 * DAY) {
    return RELATIVE.format(Math.round(seconds / (30 * DAY)), 'month');
  }
  return RELATIVE.format(Math.round(seconds / (365 * DAY)), 'year');
}

/** The full local date and time, for a tooltip. */
export function absoluteTime(iso: string): string {
  const date = new Date(iso);
  return Number.isNaN(date.getTime()) ? '' : ABSOLUTE.format(date);
}
