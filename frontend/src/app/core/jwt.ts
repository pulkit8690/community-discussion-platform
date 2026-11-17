/**
 * Reads the `exp` claim of a JWT without a library. This does NOT verify the signature (the browser cannot and
 * should not: the server does that on every request); it only lets the client avoid sending, and showing itself as
 * logged in with, a token that has certainly expired.
 */

/** A token this close to its expiry is treated as expired, so it is not sent just to be rejected in flight. */
export const EXPIRY_SKEW_MS = 5_000;

/** `exp` in seconds since the epoch, or null when the token is not a JWT with a numeric `exp`. */
export function decodeExp(token: string): number | null {
  const parts = token.split('.');
  if (parts.length !== 3 || parts[1] === '') {
    return null;
  }
  try {
    const base64 = parts[1].replace(/-/g, '+').replace(/_/g, '/');
    const padded = base64.padEnd(Math.ceil(base64.length / 4) * 4, '=');
    const payload: unknown = JSON.parse(atob(padded));
    if (typeof payload === 'object' && payload !== null && 'exp' in payload) {
      const exp = (payload as { exp: unknown }).exp;
      return typeof exp === 'number' && Number.isFinite(exp) ? exp : null;
    }
    return null;
  } catch {
    return null;
  }
}

/** True for an expired token, and also for anything that is not a readable JWT (garbage is as good as expired). */
export function isExpired(token: string, nowMs: number): boolean {
  const exp = decodeExp(token);
  return exp === null || exp * 1000 - EXPIRY_SKEW_MS <= nowMs;
}
