import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import {
  CommentResponse,
  CreateCommentRequest,
  CreatePostRequest,
  PostDetailResponse,
  PostResponse,
} from './api-types';

/** Posts, comments and replies: everything on a thread page. */
@Injectable({ providedIn: 'root' })
export class ThreadApi {
  private readonly http = inject(HttpClient);

  /**
   * Public. With a valid token the server also fills `myVote` on the post and every comment and reply. An invalid or
   * expired token makes this a 401 even though the route is public, which is why the interceptor never sends one.
   */
  getThread(postId: number): Observable<PostDetailResponse> {
    return this.http.get<PostDetailResponse>(`/api/posts/${postId}`);
  }

  createPost(communitySlug: string, request: CreatePostRequest): Observable<PostResponse> {
    return this.http.post<PostResponse>(`/api/communities/${encodeURIComponent(communitySlug)}/posts`, request);
  }

  addComment(postId: number, request: CreateCommentRequest): Observable<CommentResponse> {
    return this.http.post<CommentResponse>(`/api/posts/${postId}/comments`, request);
  }

  /** Author only; 204, and 204 again if repeated. 403 for someone else's post. The thread then shows it as [deleted]. */
  deletePost(postId: number): Observable<void> {
    return this.http.delete<void>(`/api/posts/${postId}`);
  }

  /** Author only; 204. The comment stays in the tree (its replies stay readable), shown as [deleted]. */
  deleteComment(commentId: number): Observable<void> {
    return this.http.delete<void>(`/api/comments/${commentId}`);
  }

  /** 400 when the comment is itself a reply: threads are two levels deep. */
  addReply(commentId: number, request: CreateCommentRequest): Observable<CommentResponse> {
    return this.http.post<CommentResponse>(`/api/comments/${commentId}/replies`, request);
  }
}
