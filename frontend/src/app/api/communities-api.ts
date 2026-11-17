import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { CommunityResponse } from './api-types';

@Injectable({ providedIn: 'root' })
export class CommunitiesApi {
  private readonly http = inject(HttpClient);

  /** The seeded communities (public). There is no create endpoint. */
  list(): Observable<CommunityResponse[]> {
    return this.http.get<CommunityResponse[]>('/api/communities');
  }
}
