import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';
import { CommunityResponse, MemberRole, MemberStatus } from '../api/api-types';
import { MyCommunities } from './my-communities';

function community(id: number, name: string, mine?: { role: MemberRole; status: MemberStatus }): CommunityResponse {
  return {
    id, slug: name, name, description: null, createdAt: '2026-06-01T00:00:00Z', ownerId: null, ownerName: null,
    visibility: 'PUBLIC', memberCount: 1, admins: [], myMembership: mine ?? null,
  };
}

describe('MyCommunities', () => {
  function setup() {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    return { service: TestBed.inject(MyCommunities), http: TestBed.inject(HttpTestingController) };
  }

  it('keeps only ACTIVE memberships, owners first, then admins, then by name', () => {
    const { service, http } = setup();
    service.refresh();
    http.expectOne('/api/communities').flush([
      community(1, 'zebra', { role: 'MEMBER', status: 'ACTIVE' }),
      community(2, 'alpha', { role: 'MEMBER', status: 'ACTIVE' }),
      community(3, 'pending_one', { role: 'MEMBER', status: 'PENDING' }),
      community(4, 'not_joined'),
      community(5, 'mod', { role: 'ADMIN', status: 'ACTIVE' }),
      community(6, 'mine', { role: 'OWNER', status: 'ACTIVE' }),
    ]);
    expect(service.mine().map((c) => c.slug)).toEqual(['mine', 'mod', 'alpha', 'zebra']);
  });

  it('is empty after clear() and after a failed list', () => {
    const { service, http } = setup();
    service.refresh();
    http.expectOne('/api/communities').flush([community(1, 'a', { role: 'MEMBER', status: 'ACTIVE' })]);
    expect(service.mine()).toHaveLength(1);
    service.clear();
    expect(service.mine()).toHaveLength(0);
    service.refresh();
    http.expectOne('/api/communities').flush('x', { status: 500, statusText: 'err' });
    expect(service.mine()).toHaveLength(0);
  });
});
