import { DestroyRef, Injectable, InjectionToken, computed, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { Observable, map, of, switchMap, tap } from 'rxjs';
import { MeResponse } from '../api/api-types';
import { AuthApi } from '../api/auth-api';
import { decodeExp, isExpired } from './jwt';

/** The clock, injectable so tests can move time. */
export const NOW_MS = new InjectionToken<() => number>('NOW_MS', { factory: () => () => Date.now() });

export const TOKEN_STORAGE_KEY = 'cdp.token';

/** setTimeout cannot take a delay above this (a signed 32-bit number of milliseconds). */
const MAX_TIMER_MS = 2 ** 31 - 1;

/**
 * The browser-side session: the bearer token, and who it belongs to.
 *
 * The token is kept in localStorage so a reload keeps you logged in. Trade-off, accepted on purpose: any script that
 * runs on this origin (an XSS bug, or a compromised dependency) can read localStorage and steal the token, whereas an
 * HttpOnly cookie could not be read by script. A cookie would bring CSRF handling and a server session story this
 * API deliberately does not have. The mitigations here are Angular's default output escaping, no innerHTML, no
 * third-party scripts, and the 24 h token lifetime; the server also never exposes more than an id per author.
 */
@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly api = inject(AuthApi);
  private readonly router = inject(Router);
  private readonly now = inject(NOW_MS);

  private readonly token = signal<string | null>(null);
  /** Bumped when the clock passes the token's expiry, so `isLoggedIn` is re-evaluated. */
  private readonly clockTick = signal(0);
  private expiryTimer: ReturnType<typeof setTimeout> | undefined;

  /** The signed-in user's profile; null until GET /api/me has answered (or when logged out). */
  readonly user = signal<MeResponse | null>(null);

  /** True only for a token that exists and has not expired. An expired token counts as logged out. */
  readonly isLoggedIn = computed(() => {
    this.clockTick();
    const token = this.token();
    return token !== null && !isExpired(token, this.now());
  });

  constructor() {
    const stored = readStoredToken();
    if (stored !== null) {
      if (isExpired(stored, this.now())) {
        removeStoredToken(); // an expired or unreadable token in storage is cleaned up, never trusted
      } else {
        this.setToken(stored);
      }
    }
    // A computed signal does not notice the clock moving, and a background tab or a sleeping laptop fires timers late,
    // so the expiry is also re-checked whenever the tab becomes visible again.
    const recheck = () => {
      if (!document.hidden) {
        this.recheckExpiry();
      }
    };
    document.addEventListener('visibilitychange', recheck);
    inject(DestroyRef).onDestroy(() => {
      clearTimeout(this.expiryTimer);
      document.removeEventListener('visibilitychange', recheck);
    });
  }

  /** Clears the session if the token has expired; otherwise just makes `isLoggedIn` re-read the clock. */
  recheckExpiry(): void {
    const token = this.token();
    if (token !== null && isExpired(token, this.now())) {
      this.clear();
    } else {
      this.clockTick.update((n) => n + 1);
    }
  }

  /**
   * The token to put on a request, or null. A token found expired here is cleared on the spot, so the header
   * flips to "logged out" instead of the app carrying a dead token around.
   */
  validToken(): string | null {
    const token = this.token();
    if (token === null) {
      return null;
    }
    if (isExpired(token, this.now())) {
      this.clear();
      return null;
    }
    return token;
  }

  /** Called once when the app starts: if a valid token survived the reload, fetch who it belongs to. */
  restore(): void {
    if (this.isLoggedIn() && this.user() === null) {
      this.loadUser().subscribe({ error: () => undefined }); // a failure shows as "signed in"; a 401 is handled by the interceptor
    }
  }

  /** Logs in and loads /api/me, so the header can show the username as soon as this completes. */
  login(email: string, password: string): Observable<MeResponse> {
    return this.api.login({ email, password }).pipe(
      tap((response) => this.setToken(response.accessToken)),
      switchMap(() => this.loadUser()),
    );
  }

  /** Registers, then logs in with the same credentials (the register response carries no token). */
  register(email: string, username: string, password: string): Observable<MeResponse> {
    return this.api.register({ email, username, password }).pipe(switchMap(() => this.login(email, password)));
  }

  loadUser(): Observable<MeResponse> {
    return this.api.me().pipe(tap((me) => this.user.set(me)));
  }

  logout(): void {
    this.clear();
    void this.router.navigateByUrl('/');
  }

  /** Forgets the token and the user everywhere (memory and storage). Safe to call when already logged out. */
  clear(): void {
    clearTimeout(this.expiryTimer);
    this.token.set(null);
    this.user.set(null);
    removeStoredToken();
    this.clockTick.update((n) => n + 1);
  }

  /** Where to go after logging in: the page that sent us to /login, if it is a safe in-app path. */
  safeReturnUrl(returnUrl: string | null | undefined): string {
    return returnUrl && returnUrl.startsWith('/') && !returnUrl.startsWith('//') ? returnUrl : '/';
  }

  private setToken(token: string): void {
    this.token.set(token);
    writeStoredToken(token);
    this.scheduleExpiry(token);
    this.clockTick.update((n) => n + 1);
  }

  /** Clears the session at the moment the token expires, even if the user does nothing. */
  private scheduleExpiry(token: string): void {
    clearTimeout(this.expiryTimer);
    const exp = decodeExp(token);
    if (exp === null) {
      return;
    }
    const delay = Math.min(Math.max(exp * 1000 - this.now(), 0), MAX_TIMER_MS);
    this.expiryTimer = setTimeout(() => this.recheckExpiry(), delay);
  }
}

// localStorage can throw (private mode, blocked site data), so every access is guarded: no storage means no persistence.

function readStoredToken(): string | null {
  try {
    return localStorage.getItem(TOKEN_STORAGE_KEY);
  } catch {
    return null;
  }
}

function writeStoredToken(token: string): void {
  try {
    localStorage.setItem(TOKEN_STORAGE_KEY, token);
  } catch {
    /* not persisted; the session still works until reload */
  }
}

function removeStoredToken(): void {
  try {
    localStorage.removeItem(TOKEN_STORAGE_KEY);
  } catch {
    /* nothing to remove */
  }
}
