import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import {
  CommentResponse,
  CreateCommentRequest,
  CreatePostRequest,
  PostDetailResponse,
  PostResponse,
} from './api-types';

export type CommentSortName = 'best' | 'top' | 'new';

/** Posts, comments and replies: everything on a thread page. */
@Injectable({ providedIn: 'root' })
export class ThreadApi {
  private readonly http = inject(HttpClient);

  /**
   * Public. With a valid token the server also fills `myVote` on the post and every comment and reply. An invalid or
   * expired token makes this a 401 even though the route is public, which is why the interceptor never sends one.
   */
  getThread(postId: number, commentSort: CommentSortName = 'best'): Observable<PostDetailResponse> {
    // the default sort is left out of the URL, so the plain thread request stays exactly /api/posts/{id}
    const params = commentSort === 'best' ? new HttpParams() : new HttpParams().set('commentSort', commentSort);
    return this.http.get<PostDetailResponse>(`/api/posts/${postId}`, { params });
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

  /** Author only: change the body (the title cannot change). The response carries editedAt. */
  editPost(postId: number, body: string): Observable<PostResponse> {
    return this.http.put<PostResponse>(`/api/posts/${postId}`, { body });
  }

  editComment(commentId: number, body: string): Observable<CommentResponse> {
    return this.http.put<CommentResponse>(`/api/comments/${commentId}`, { body });
  }

  /** Owner or admin of the community: the post is removed (not deleted); 204. */
  removePost(postId: number): Observable<void> {
    return this.http.post<void>(`/api/posts/${postId}/remove`, null);
  }

  removeComment(commentId: number): Observable<void> {
    return this.http.post<void>(`/api/comments/${commentId}/remove`, null);
  }
}
