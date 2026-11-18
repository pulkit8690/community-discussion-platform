import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { JoinDecision, JoinRequestView, MemberRole, MemberView, Membership } from './api-types';

/** Membership calls. Every one needs a token; who may call which is decided by the server (owner, admin, member). */
@Injectable({ providedIn: 'root' })
export class MembershipApi {
  private readonly http = inject(HttpClient);

  private base(slug: string): string {
    return `/api/communities/${encodeURIComponent(slug)}`;
  }

  /** Join (public: ACTIVE at once; private: a PENDING request). Idempotent. */
  join(slug: string): Observable<Membership> {
    return this.http.put<Membership>(`${this.base(slug)}/membership`, null);
  }

  /** Leave, or cancel a pending request. 409 for the owner. */
  leave(slug: string): Observable<void> {
    return this.http.delete<void>(`${this.base(slug)}/membership`);
  }

  /** Owner or admin. */
  joinRequests(slug: string): Observable<JoinRequestView[]> {
    return this.http.get<JoinRequestView[]>(`${this.base(slug)}/join-requests`);
  }

  decide(slug: string, username: string, decision: JoinDecision): Observable<void> {
    return this.http.put<void>(`${this.base(slug)}/join-requests/${encodeURIComponent(username)}`, { decision });
  }

  /** Owner or admin. */
  members(slug: string): Observable<MemberView[]> {
    return this.http.get<MemberView[]>(`${this.base(slug)}/members`);
  }

  removeMember(slug: string, username: string): Observable<void> {
    return this.http.delete<void>(`${this.base(slug)}/members/${encodeURIComponent(username)}`);
  }

  /** Owner only. */
  changeRole(slug: string, username: string, role: MemberRole): Observable<MemberView> {
    return this.http.put<MemberView>(`${this.base(slug)}/members/${encodeURIComponent(username)}/role`, { role });
  }
}
