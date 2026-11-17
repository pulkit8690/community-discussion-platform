import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { SearchResponse } from './api-types';

@Injectable({ providedIn: 'root' })
export class SearchApi {
  private readonly http = inject(HttpClient);

  /** Public. `q` must be 2 to 200 characters after trimming, else the server answers 400. */
  search(q: string): Observable<SearchResponse> {
    return this.http.get<SearchResponse>('/api/search', { params: new HttpParams().set('q', q) });
  }
}
