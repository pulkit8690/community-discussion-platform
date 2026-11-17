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

  it('on a 401 clears the session and goes to /login with a returnUrl', async () => {
    const auth = setup(validToken());
    await router.navigateByUrl('/posts/7');
    const navigate = vi.spyOn(router, 'navigate').mockResolvedValue(true);

    let status = 0;
    http.get('/api/me').subscribe({ error: (e) => (status = e.status) });
    backend.expectOne('/api/me').flush({ title: 'Unauthorized', status: 401 }, { status: 401, statusText: 'Unauthorized' });

    expect(status).toBe(401); // the caller still sees the error
    expect(auth.isLoggedIn()).toBe(false);
    expect(localStorage.getItem(TOKEN_STORAGE_KEY)).toBeNull();
    expect(navigate).toHaveBeenCalledWith(['/login'], { queryParams: { returnUrl: '/posts/7' } });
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
});
