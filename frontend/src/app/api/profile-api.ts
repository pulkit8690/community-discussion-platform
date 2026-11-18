import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { Paged, Profile, UserComment, UserPost } from './api-types';

/** Public profiles. The lists are filtered for whoever asks (a private community's posts show only to its members). */
@Injectable({ providedIn: 'root' })
export class ProfileApi {
  private readonly http = inject(HttpClient);

  private base(username: string): string {
    return `/api/users/${encodeURIComponent(username)}`;
  }

  /** 404 for an unknown username. */
  profile(username: string): Observable<Profile> {
    return this.http.get<Profile>(this.base(username));
  }

  posts(username: string, page = 0): Observable<Paged<UserPost>> {
    return this.http.get<Paged<UserPost>>(`${this.base(username)}/posts`, { params: new HttpParams().set('page', page) });
  }

  comments(username: string, page = 0): Observable<Paged<UserComment>> {
    return this.http.get<Paged<UserComment>>(`${this.base(username)}/comments`, { params: new HttpParams().set('page', page) });
  }
}
