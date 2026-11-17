import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { LoginRequest, MeResponse, RegisterRequest, RegisterResponse, TokenResponse } from './api-types';

/** Raw calls to /api/auth and /api/me. Session state lives in AuthService, not here. */
@Injectable({ providedIn: 'root' })
export class AuthApi {
  private readonly http = inject(HttpClient);

  register(request: RegisterRequest): Observable<RegisterResponse> {
    return this.http.post<RegisterResponse>('/api/auth/register', request);
  }

  login(request: LoginRequest): Observable<TokenResponse> {
    return this.http.post<TokenResponse>('/api/auth/login', request);
  }

  me(): Observable<MeResponse> {
    return this.http.get<MeResponse>('/api/me');
  }
}
