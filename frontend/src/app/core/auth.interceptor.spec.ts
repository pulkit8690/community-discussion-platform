import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { vi } from 'vitest';
import { authInterceptor } from './auth.interceptor';
import { AuthService, NOW_MS, TOKEN_STORAGE_KEY } from './auth.service';
import { fakeJwt } from './testing';

@Component({ template: '' })
class BlankPage {}

const NOW = Date.parse('2026-06-01T12:00:00Z');
const validToken = () => fakeJwt(Math.floor(NOW / 1000) + 3600);

describe('authInterceptor', () => {
  let http: HttpClient;
  let backend: HttpTestingController;
  let router: Router;
  let nowMs = NOW;

  function setup(storedToken: string | null): AuthService {
    nowMs = NOW;
    localStorage.clear();
    if (storedToken !== null) {
      localStorage.setItem(TOKEN_STORAGE_KEY, storedToken);
    }
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([authInterceptor])),
        provideHttpClientTesting(),
        provideRouter([
          { path: 'login', component: BlankPage },
          { path: 'posts/:id', component: BlankPage },
        ]),
        { provide: NOW_MS, useValue: () => nowMs },
      ],
    });
    http = TestBed.inject(HttpClient);
    backend = TestBed.inject(HttpTestingController);
    router = TestBed.inject(Router);
    return TestBed.inject(AuthService);
  }

  afterEach(() => {
    backend.verify();
    localStorage.clear();
  });

  it('attaches the Bearer token to /api/ requests', () => {
    const token = validToken();
    setup(token);

    http.get('/api/communities').subscribe();

    const request = backend.expectOne('/api/communities');
    expect(request.request.headers.get('Authorization')).toBe(`Bearer ${token}`);
    request.flush([]);
  });

  it('never touches requests that are not /api/ (other paths, other origins)', () => {
    setup(validToken());

    http.get('/assets/config.json').subscribe();
    http.get('https://other.example/api/communities').subscribe();

    expect(backend.expectOne('/assets/config.json').request.headers.has('Authorization')).toBe(false);
    const foreign = backend.expectOne('https://other.example/api/communities');
    expect(foreign.request.headers.has('Authorization')).toBe(false);
    backend.match(() => true).forEach((r) => r.flush({}));
  });

  it('does not send an expired token, and clears it', () => {
    const auth = setup(validToken());
    expect(auth.isLoggedIn()).toBe(true);

    nowMs = NOW + 2 * 3600 * 1000; // the page stayed open past the token's expiry

    http.get('/api/posts/1').subscribe();

    const request = backend.expectOne('/api/posts/1');
    expect(request.request.headers.has('Authorization')).toBe(false);
    expect(auth.isLoggedIn()).toBe(false);
    expect(localStorage.getItem(TOKEN_STORAGE_KEY)).toBeNull();
    request.flush({});
  });

  it('on a 401 for an action, clears the session and goes to /login with a returnUrl', async () => {
    const auth = setup(validToken());
    await router.navigateByUrl('/posts/7');
    const navigate = vi.spyOn(router, 'navigate').mockResolvedValue(true);

    let status = 0;
    http.post('/api/posts/7/comments', { body: 'hi' }).subscribe({ error: (e) => (status = e.status) });
    backend.expectOne('/api/posts/7/comments').flush({ title: 'Unauthorized', status: 401 }, { status: 401, statusText: 'Unauthorized' });

    expect(status).toBe(401); // the caller still sees the error
    expect(auth.isLoggedIn()).toBe(false);
    expect(localStorage.getItem(TOKEN_STORAGE_KEY)).toBeNull();
    expect(navigate).toHaveBeenCalledWith(['/login'], { queryParams: { returnUrl: '/posts/7' } });
  });

  it('a 401 on the startup /api/me check drops the session quietly: no redirect off the current page', async () => {
    const auth = setup(validToken());
    await router.navigateByUrl('/posts/7');
    const navigate = vi.spyOn(router, 'navigate').mockResolvedValue(true);

    http.get('/api/me').subscribe({ error: () => undefined });
    backend.expectOne('/api/me').flush({ title: 'Unauthorized' }, { status: 401, statusText: 'Unauthorized' });

    expect(auth.isLoggedIn()).toBe(false);
    expect(localStorage.getItem(TOKEN_STORAGE_KEY)).toBeNull();
    expect(navigate).not.toHaveBeenCalled();
  });

  it('a 401 from login or register is just "wrong credentials": no clear, no redirect', () => {
    const auth = setup(validToken());
    const navigate = vi.spyOn(router, 'navigate').mockResolvedValue(true);

    http.post('/api/auth/login', {}).subscribe({ error: () => undefined });
    backend.expectOne('/api/auth/login').flush({ title: 'Authentication failed' }, { status: 401, statusText: 'Unauthorized' });
    http.post('/api/auth/register', {}).subscribe({ error: () => undefined });
    backend.expectOne('/api/auth/register').flush({ title: 'x' }, { status: 401, statusText: 'Unauthorized' });

    expect(auth.isLoggedIn()).toBe(true);
    expect(navigate).not.toHaveBeenCalled();
  });

  describe('a 401 on a request that carried a token', () => {
    const unauthorized = { status: 401, statusText: 'Unauthorized' };

    it.each(['/api/communities', '/api/communities/java', '/api/communities/java/feed?page=0&size=20', '/api/posts/7'])(
      'on the PUBLIC GET %s: clears the session and retries once WITHOUT the token, with no redirect',
      (url) => {
        const auth = setup(validToken());
        const navigate = vi.spyOn(router, 'navigate').mockResolvedValue(true);

        let body: unknown;
        http.get(url).subscribe((b) => (body = b));
        const first = backend.expectOne(url);
        expect(first.request.headers.has('Authorization')).toBe(true);
        first.flush({ title: 'Unauthorized' }, unauthorized);

        const retry = backend.expectOne(url);
        expect(retry.request.headers.has('Authorization')).toBe(false);
        retry.flush({ ok: true });

        expect(body).toEqual({ ok: true }); // the caller never saw the 401
        expect(auth.isLoggedIn()).toBe(false);
        expect(localStorage.getItem(TOKEN_STORAGE_KEY)).toBeNull();
        expect(navigate).not.toHaveBeenCalled();
      },
    );

    it('retries a public GET only once: a second 401 reaches the caller and nothing loops', () => {
      setup(validToken());
      const navigate = vi.spyOn(router, 'navigate').mockResolvedValue(true);

      let status = 0;
      http.get('/api/posts/7').subscribe({ error: (e) => (status = e.status) });
      backend.expectOne('/api/posts/7').flush({}, unauthorized);
      backend.expectOne('/api/posts/7').flush({}, unauthorized); // the retry is refused too
      backend.expectNone('/api/posts/7');

      expect(status).toBe(401);
      expect(navigate).not.toHaveBeenCalled();
    });

    it.each([
      ['PUT', '/api/posts/7/vote'],
      ['POST', '/api/posts/7/comments'],
      ['POST', '/api/comments/3/replies'],
      ['POST', '/api/communities/java/posts'],
      ['POST', '/api/communities'],
      ['DELETE', '/api/communities/java'], // same path as a public GET, but a delete is an action: no retry
      ['DELETE', '/api/posts/7'],
      ['DELETE', '/api/comments/3'],
    ])('on the authenticated action %s %s: clears the session and redirects to /login, no retry', async (method, url) => {
      const auth = setup(validToken());
      await router.navigateByUrl('/posts/7');
      const navigate = vi.spyOn(router, 'navigate').mockResolvedValue(true);

      http.request(method, url, { body: {} }).subscribe({ error: () => undefined });
      backend.expectOne(url).flush({ title: 'Unauthorized' }, unauthorized);
      backend.expectNone(url); // not retried

      expect(auth.isLoggedIn()).toBe(false);
      expect(navigate).toHaveBeenCalledWith(['/login'], { queryParams: { returnUrl: '/posts/7' } });
    });
  });
});
