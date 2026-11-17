import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { CommunityResponse, CreateCommunityRequest } from './api-types';

@Injectable({ providedIn: 'root' })
export class CommunitiesApi {
  private readonly http = inject(HttpClient);

  /** Every community that has not been deleted (public), seeded and user-created. */
  list(): Observable<CommunityResponse[]> {
    return this.http.get<CommunityResponse[]>('/api/communities');
  }

  /** One community with its owner (public). 404 when it is unknown or deleted. */
  get(slug: string): Observable<CommunityResponse> {
    return this.http.get<CommunityResponse>(`/api/communities/${encodeURIComponent(slug)}`);
  }

  /** The caller becomes the owner. 400 for an invalid or reserved slug, 409 for a taken one (a deleted slug stays taken). */
  create(request: CreateCommunityRequest): Observable<CommunityResponse> {
    return this.http.post<CommunityResponse>('/api/communities', request);
  }

  /** Owner only; 204. 403 for anyone else and for the seeded communities, 404 if unknown or already deleted. */
  delete(slug: string): Observable<void> {
    return this.http.delete<void>(`/api/communities/${encodeURIComponent(slug)}`);
  }
}
