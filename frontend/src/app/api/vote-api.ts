import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { VoteResponse, VoteValue } from './api-types';

@Injectable({ providedIn: 'root' })
export class VoteApi {
  private readonly http = inject(HttpClient);

  /** PUT is idempotent: `value` is the desired state. The response carries the new score for the UI to show. */
  votePost(postId: number, value: VoteValue): Observable<VoteResponse> {
    return this.http.put<VoteResponse>(`/api/posts/${postId}/vote`, { value });
  }

  /** Comments and replies are the same kind of row, so they share this endpoint. */
  voteComment(commentId: number, value: VoteValue): Observable<VoteResponse> {
    return this.http.put<VoteResponse>(`/api/comments/${commentId}/vote`, { value });
  }
}
