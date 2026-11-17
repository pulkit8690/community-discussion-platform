import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { vi } from 'vitest';
import { AuthService, NOW_MS, TOKEN_STORAGE_KEY } from './auth.service';
import { decodeExp, isExpired } from './jwt';
import { fakeJwt } from './testing';

const NOW = Date.parse('2026-06-01T12:00:00Z');
const inSeconds = (s: number) => Math.floor((NOW + s * 1000) / 1000);

describe('AuthService and JWT exp handling', () => {
  let nowMs: number;

  function createService(): { auth: AuthService; http: HttpTestingController } {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: NOW_MS, useValue: () => nowMs },
      ],
    });
    return { auth: TestBed.inject(AuthService), http: TestBed.inject(HttpTestingController) };
  }

  beforeEach(() => {
    nowMs = NOW;
    localStorage.clear();
  });

  afterEach(() => {
    vi.useRealTimers();
    localStorage.clear();
  });

  it('reads exp from the payload and treats garbage as expired', () => {
    expect(decodeExp(fakeJwt(1_800_000_000))).toBe(1_800_000_000);
    expect(decodeExp(fakeJwt(null))).toBeNull(); // no exp claim
    expect(decodeExp('not-a-jwt')).toBeNull();
    expect(decodeExp('a.%%%.c')).toBeNull();
    expect(decodeExp('a.bm90LWpzb24.c')).toBeNull(); // payload is not JSON
    expect(isExpired('garbage', NOW)).toBe(true);
    expect(isExpired(fakeJwt(inSeconds(3600)), NOW)).toBe(false);
    expect(isExpired(fakeJwt(inSeconds(-1)), NOW)).toBe(true);
    expect(isExpired(fakeJwt(inSeconds(2)), NOW)).toBe(true); // inside the 5 s skew: not worth sending
  });

  it('is logged in with a valid stored token', () => {
    localStorage.setItem(TOKEN_STORAGE_KEY, fakeJwt(inSeconds(3600)));
    const { auth } = createService();

    expect(auth.isLoggedIn()).toBe(true);
    expect(auth.validToken()).not.toBeNull();
  });

  it('treats an expired stored token as logged out and clears it', () => {
    localStorage.setItem(TOKEN_STORAGE_KEY, fakeJwt(inSeconds(-60)));
    const { auth } = createService();

    expect(auth.isLoggedIn()).toBe(false);
    expect(localStorage.getItem(TOKEN_STORAGE_KEY)).toBeNull();
  });

  it('treats a garbage stored token as logged out and clears it', () => {
    localStorage.setItem(TOKEN_STORAGE_KEY, 'definitely-not-a-token');
    const { auth } = createService();

    expect(auth.isLoggedIn()).toBe(false);
    expect(auth.validToken()).toBeNull();
    expect(localStorage.getItem(TOKEN_STORAGE_KEY)).toBeNull();
  });

  it('asking for the token after it expired clears the session for good', () => {
    localStorage.setItem(TOKEN_STORAGE_KEY, fakeJwt(inSeconds(60)));
    const { auth } = createService();
    expect(auth.isLoggedIn()).toBe(true);

    nowMs = NOW + 61_000; // the token has now expired; nothing has told the service yet
    expect(auth.validToken()).toBeNull(); // every request asks, so a dead token is dropped before it is sent
    expect(auth.isLoggedIn()).toBe(false);
    expect(localStorage.getItem(TOKEN_STORAGE_KEY)).toBeNull();
  });

  it('re-checks the expiry when the tab becomes visible again (timers run late in background tabs)', () => {
    localStorage.setItem(TOKEN_STORAGE_KEY, fakeJwt(inSeconds(60)));
    const { auth } = createService();

    nowMs = NOW + 61_000;
    document.dispatchEvent(new Event('visibilitychange'));

    expect(auth.isLoggedIn()).toBe(false);
    expect(localStorage.getItem(TOKEN_STORAGE_KEY)).toBeNull();
  });

  it('clears an expiring session by itself when the timer fires', () => {
    vi.useFakeTimers();
    const token = fakeJwt(inSeconds(60));
    localStorage.setItem(TOKEN_STORAGE_KEY, token);
    const { auth } = createService();
    expect(auth.isLoggedIn()).toBe(true);

    nowMs = NOW + 61_000;
    vi.advanceTimersByTime(61_000);

    expect(auth.isLoggedIn()).toBe(false);
    expect(localStorage.getItem(TOKEN_STORAGE_KEY)).toBeNull();
  });

  it('login stores the token, loads /api/me, and logout clears both', () => {
    const { auth, http } = createService();
    const token = fakeJwt(inSeconds(3600));

    let loaded: string | undefined;
    auth.login('me@example.com', 'secret-password').subscribe((me) => (loaded = me.email));
    const login = http.expectOne('/api/auth/login');
    expect(login.request.body).toEqual({ email: 'me@example.com', password: 'secret-password' });
    login.flush({ accessToken: token, tokenType: 'Bearer', expiresIn: 3600 });
    http.expectOne('/api/me').flush({ id: 7, email: 'me@example.com', createdAt: '2026-06-01T12:00:00Z' });

    expect(loaded).toBe('me@example.com');
    expect(auth.isLoggedIn()).toBe(true);
    expect(auth.user()?.email).toBe('me@example.com');
    expect(localStorage.getItem(TOKEN_STORAGE_KEY)).toBe(token);

    auth.logout();
    expect(auth.isLoggedIn()).toBe(false);
    expect(auth.user()).toBeNull();
    expect(localStorage.getItem(TOKEN_STORAGE_KEY)).toBeNull();
    http.verify();
  });

  it('only follows a return URL that stays inside the app', () => {
    const { auth } = createService();

    expect(auth.safeReturnUrl('/posts/7')).toBe('/posts/7');
    expect(auth.safeReturnUrl('https://evil.example')).toBe('/');
    expect(auth.safeReturnUrl('//evil.example')).toBe('/');
    expect(auth.safeReturnUrl(undefined)).toBe('/');
  });
});
