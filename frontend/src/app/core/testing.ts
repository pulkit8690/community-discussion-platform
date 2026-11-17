/** Test helpers (used only by *.spec.ts files). */

function base64Url(text: string): string {
  return btoa(text).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

/** An unsigned JWT-shaped string with the given `exp` (seconds). The client never checks signatures, so this is enough. */
export function fakeJwt(expSeconds: number | null, sub = '1'): string {
  const header = base64Url(JSON.stringify({ alg: 'HS256', typ: 'JWT' }));
  const claims: Record<string, unknown> = { sub };
  if (expSeconds !== null) {
    claims['exp'] = expSeconds;
  }
  return `${header}.${base64Url(JSON.stringify(claims))}.signature`;
}
