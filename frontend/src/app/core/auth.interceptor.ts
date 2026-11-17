import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { Router } from '@angular/router';
import { catchError, throwError } from 'rxjs';
import { AuthService } from './auth.service';

/** The two requests whose 401 means "wrong credentials", not "your session is gone". */
const CREDENTIAL_URLS = ['/api/auth/login', '/api/auth/register'];

/**
 * - Only /api/ requests are touched; anything else (other origins, static files) passes through untouched, so the
 *   token can never leak to another host.
 * - The Bearer header is added only for a token that has not expired. An expired token is cleared and NOT sent:
 *   the server answers 401 to any bad token, even on a public route, so sending a stale one would break public pages.
 * - A 401 on any other request means the server no longer accepts the session: clear it and go to /login, remembering
 *   where the user was so login can bring them back.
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
      if (error instanceof HttpErrorResponse && error.status === 401 && !isCredentialRequest(request.url)) {
        auth.clear();
        const current = router.url;
        if (!current.startsWith('/login') && !current.startsWith('/register')) {
          void router.navigate(['/login'], { queryParams: { returnUrl: current } });
        }
      }
      return throwError(() => error);
    }),
  );
};

function isCredentialRequest(url: string): boolean {
  const path = url.split('?')[0];
  return CREDENTIAL_URLS.includes(path);
}
