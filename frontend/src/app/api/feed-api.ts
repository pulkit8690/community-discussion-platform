import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { FeedResponse, HomeFeedResponse } from './api-types';

export type FeedSortName = 'hot' | 'new' | 'top' | 'rising' | 'controversial';
export type FeedPeriodName = 'hour' | 'day' | 'week' | 'month' | 'year' | 'all';

export const FEED_SORTS: FeedSortName[] = ['hot', 'new', 'top', 'rising', 'controversial'];
export const FEED_PERIODS: FeedPeriodName[] = ['hour', 'day', 'week', 'month', 'year', 'all'];

/** Top and controversial are the only sorts that take a time window. */
export function usesPeriod(sort: FeedSortName): boolean {
  return sort === 'top' || sort === 'controversial';
}

/**
 * The query parameters for a sort. Defaults are omitted (hot, day), so the default request is exactly the one the server
 * caches (page 0, size 20, hot) and its URL stays short.
 */
function sortParams(base: HttpParams, sort: FeedSortName, period: FeedPeriodName): HttpParams {
  let params = base;
  if (sort !== 'hot') {
    params = params.set('sort', sort);
  }
  if (usesPeriod(sort) && period !== 'day') {
    params = params.set('t', period);
  }
  return params;
}

@Injectable({ providedIn: 'root' })
export class FeedApi {
  private readonly http = inject(HttpClient);

  /**
   * One page of a community feed (public). `page` >= 0 and `size` 1 to 50, else the server answers 400. Only hot, page 0, size 20
   * is cached server-side, so that is the cheapest request.
   */
  feed(slug: string, page = 0, size = 20, sort: FeedSortName = 'hot', period: FeedPeriodName = 'day'): Observable<FeedResponse> {
    const params = sortParams(new HttpParams().set('page', page).set('size', size), sort, period);
    return this.http.get<FeedResponse>(`/api/communities/${encodeURIComponent(slug)}/feed`, { params });
  }

  /** The feed across every public community (public). Same paging and sort rules as a community feed. */
  popular(page = 0, size = 20, sort: FeedSortName = 'hot', period: FeedPeriodName = 'day'): Observable<FeedResponse> {
    const params = sortParams(new HttpParams().set('page', page).set('size', size), sort, period);
    return this.http.get<FeedResponse>('/api/popular', { params });
  }

  /** Needs a token. Posts from the communities the caller joined; the public feed (personalised=false) when they joined none. */
  home(page = 0, size = 20, sort: FeedSortName = 'hot', period: FeedPeriodName = 'day'): Observable<HomeFeedResponse> {
    const params = sortParams(new HttpParams().set('page', page).set('size', size), sort, period);
    return this.http.get<HomeFeedResponse>('/api/feed/home', { params });
  }
}
