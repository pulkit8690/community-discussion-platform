import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { ReportPage, ReportReason, ReportStatus, ReportView } from './api-types';

@Injectable({ providedIn: 'root' })
export class ReportApi {
  private readonly http = inject(HttpClient);

  reportPost(id: number, reason: ReportReason, details?: string): Observable<ReportView> {
    return this.http.post<ReportView>(`/api/posts/${id}/report`, { reason, details });
  }

  reportComment(id: number, reason: ReportReason, details?: string): Observable<ReportView> {
    return this.http.post<ReportView>(`/api/comments/${id}/report`, { reason, details });
  }

  /** Owner or admin; 20 per page, newest first. */
  list(slug: string, status: ReportStatus = 'OPEN', page = 0): Observable<ReportPage> {
    const params = new HttpParams().set('status', status).set('page', page);
    return this.http.get<ReportPage>(`/api/communities/${encodeURIComponent(slug)}/reports`, { params });
  }

  /** DISMISS closes the report; REMOVE removes the reported post or comment and closes it. */
  resolve(id: number, action: 'DISMISS' | 'REMOVE'): Observable<ReportView> {
    return this.http.post<ReportView>(`/api/reports/${id}/resolve`, { action });
  }
}
