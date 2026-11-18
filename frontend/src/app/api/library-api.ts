import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { SavedPage } from './api-types';

/** The caller's saved posts and comments (token needed). */
@Injectable({ providedIn: 'root' })
export class LibraryApi {
  private readonly http = inject(HttpClient);

  /** Newest save first; 20 per page by default, size 1 to 50. */
  saved(page = 0, size = 20): Observable<SavedPage> {
    const params = new HttpParams().set('page', page).set('size', size);
    return this.http.get<SavedPage>('/api/me/saved', { params });
  }

  unsavePost(id: number): Observable<void> {
    return this.http.delete<void>(`/api/posts/${id}/save`);
  }

  unsaveComment(id: number): Observable<void> {
    return this.http.delete<void>(`/api/comments/${id}/save`);
  }
}
