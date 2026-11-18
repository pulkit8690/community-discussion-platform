import { HttpErrorResponse, HttpInterceptorFn, HttpRequest } from '@angular/common/http';
import { inject } from '@angular/core';
import { Router } from '@angular/router';
import { catchError, throwError } from 'rxjs';
import { AuthService } from './auth.service';

/** The two requests whose 401 means "wrong credentials", not "your session is gone". */
const CREDENTIAL_URLS = ['/api/auth/login', '/api/auth/register'];

/**
 * The public GET routes (the server's permit list). They work without a token, so a 401 on one of them can only mean
 * the token we sent was bad.
 */
const PUBLIC_GETS = [/^\/api\/communities$/, /^\/api\/communities\/[^/]+$/, /^\/api\/communities\/[^/]+\/feed$/, /^\/api\/posts\/\d+$/, /^\/api\/search$/, /^\/api\/popular$/, /^\/api\/users\/[^/]+$/, /^\/api\/users\/[^/]+\/(posts|comments)$/];

/**
 * The startup check "who am I?" is not a user action: if its token is rejected the session is just dropped, quietly.
 * (Redirecting from it would throw a visitor with a stale token off a public page they only wanted to read.)
 */
const SESSION_CHECK = '/api/me';

/**
 * - Only /api/ requests are touched; anything else (other origins, static files) passes through untouched, so the
 *   token can never leak to another host.
 * - The Bearer header is added only for a token that has not expired. An expired token is cleared and NOT sent.
 * - A 401 for a request that carried a token, on a PUBLIC GET (communities, feed, thread, search): the server rejected
 *   the token itself (for example it was signed with an old secret). The session is cleared and the request is retried
 *   ONCE without the token, so a public page still loads, just as a logged-out visitor sees it.
 * - A 401 on /api/me (the check done when the app starts) just clears the session: no redirect.
 * - A 401 on anything else (create post, comment, reply, vote) means an action needs a session that is gone:
 *   clear it and go to /login, remembering where the user was so login can bring them back.
 * - A 401 from login or register is just "wrong credentials" and is left alone.
 */
export const authInterceptor: HttpInterceptorFn = (request, next) => {
  if (!request.url.startsWith('/api/')) {
    return next(request);
  }
  const auth = inject(AuthService);
  const router = inject(Router);

  const token = auth.validToken();
  const outgoing = token === null ? request : request.clone({ setHeaders: { Authorization: `Bearer ${token}` } });

  return next(outgoing).pipe(
    catchError((error: unknown) => {
      if (!(error instanceof HttpErrorResponse) || error.status !== 401 || isCredentialRequest(request.url)) {
        return throwError(() => error);
      }
      if (isPublicGet(request)) {
        if (token === null) {
          return throwError(() => error); // nothing to drop: a public route refused an anonymous request
        }
        auth.clear();
        return next(request); // one retry, without the token; this call is not wrapped, so it cannot loop
      }
      auth.clear();
      if (pathOf(request.url) === SESSION_CHECK) {
        return throwError(() => error);
      }
      const current = router.url;
      if (!current.startsWith('/login') && !current.startsWith('/register')) {
        void router.navigate(['/login'], { queryParams: { returnUrl: current } });
      }
      return throwError(() => error);
    }),
  );
};

function pathOf(url: string): string {
  return url.split('?')[0];
}

function isCredentialRequest(url: string): boolean {
  return CREDENTIAL_URLS.includes(pathOf(url));
}

function isPublicGet(request: HttpRequest<unknown>): boolean {
  return request.method === 'GET' && PUBLIC_GETS.some((pattern) => pattern.test(pathOf(request.url)));
}
