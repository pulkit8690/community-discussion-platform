import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { FeedResponse, HomeFeedResponse } from './api-types';

@Injectable({ providedIn: 'root' })
export class FeedApi {
  private readonly http = inject(HttpClient);

  /**
   * The hot feed of a community (public). `page` >= 0 and `size` 1 to 50, else the server answers 400.
   * Only page 0 at size 20 is cached server-side, so that is the cheapest request.
   */
  feed(slug: string, page = 0, size = 20): Observable<FeedResponse> {
    const params = new HttpParams().set('page', page).set('size', size);
    return this.http.get<FeedResponse>(`/api/communities/${encodeURIComponent(slug)}/feed`, { params });
  }

  /** The feed across every public community (public). Same paging rules as a community feed. */
  popular(page = 0, size = 20): Observable<FeedResponse> {
    const params = new HttpParams().set('page', page).set('size', size);
    return this.http.get<FeedResponse>('/api/popular', { params });
  }

  /** Needs a token. Posts from the communities the caller joined; the public feed (personalised=false) when they joined none. */
  home(page = 0, size = 20): Observable<HomeFeedResponse> {
    const params = new HttpParams().set('page', page).set('size', size);
    return this.http.get<HomeFeedResponse>('/api/feed/home', { params });
  }
}
