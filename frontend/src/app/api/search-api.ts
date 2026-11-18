import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { AnswerResponse, SearchResponse } from './api-types';

@Injectable({ providedIn: 'root' })
export class SearchApi {
  private readonly http = inject(HttpClient);

  /** Public. `q` must be 2 to 200 characters after trimming, else the server answers 400. */
  search(q: string): Observable<SearchResponse> {
    return this.http.get<SearchResponse>('/api/search', { params: new HttpParams().set('q', q) });
  }

  /**
   * Public. The AI summary for a search. Always 200 with a `status` (never an error page); 429 when rate limited.
   * Callers treat any failure as "no summary card".
   */
  answer(q: string): Observable<AnswerResponse> {
    return this.http.get<AnswerResponse>('/api/search/answer', { params: new HttpParams().set('q', q) });
  }
}
