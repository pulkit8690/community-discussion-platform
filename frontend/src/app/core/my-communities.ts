import { Injectable, computed, inject, signal } from '@angular/core';
import { CommunityResponse } from '../api/api-types';
import { CommunitiesApi } from '../api/communities-api';

/**
 * The communities the signed-in person is an ACTIVE member of, for the left sidebar. It comes from the same list call as
 * the community list (the server fills myMembership for a caller with a token), so no extra endpoint is needed. Call
 * {@link refresh} after anything that changes membership: join, leave, create, delete, removal.
 */
@Injectable({ providedIn: 'root' })
export class MyCommunities {
  private readonly api = inject(CommunitiesApi);

  private readonly all = signal<CommunityResponse[]>([]);
  /** Active memberships only (a pending request is not a membership), owners first, then by name. */
  readonly mine = computed(() =>
    this.all()
      .filter((c) => c.myMembership?.status === 'ACTIVE')
      .sort((a, b) => rank(a) - rank(b) || a.name.localeCompare(b.name)),
  );

  /** True when the person is an ACTIVE owner or admin of the community with this id (the server still decides). */
  isLeader(communityId: number): boolean {
    const role = this.all().find((c) => c.id === communityId)?.myMembership;
    return role?.status === 'ACTIVE' && (role.role === 'OWNER' || role.role === 'ADMIN');
  }

  refresh(): void {
    this.api.list().subscribe({
      next: (list) => this.all.set(list),
      error: () => this.all.set([]), // the sidebar is a convenience: a failed list just leaves it empty
    });
  }

  clear(): void {
    this.all.set([]);
  }
}

function rank(c: CommunityResponse): number {
  const role = c.myMembership?.role;
  return role === 'OWNER' ? 0 : role === 'ADMIN' ? 1 : 2;
}
