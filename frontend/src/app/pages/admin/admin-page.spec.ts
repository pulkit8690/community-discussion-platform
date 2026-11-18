import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { describe, expect, it } from 'vitest';
import { CommunityResponse, Membership, Visibility } from '../../api/api-types';
import { AuthService } from '../../core/auth.service';
import { AdminPage } from './admin-page';

function community(visibility: Visibility, mine: Membership | null): CommunityResponse {
  return {
    id: 1, slug: 'club', name: 'Club', description: null, createdAt: '2026-06-01T00:00:00Z', ownerId: 9, ownerName: 'boss',
    visibility, memberCount: 3, admins: ['boss'], myMembership: mine,
  };
}

/** Let microtasks and timers run, then render: rxResource delivers values asynchronously. (whenStable would wait for open requests.) */
async function settle(fixture: { detectChanges(): void }): Promise<void> {
  await new Promise((resolve) => setTimeout(resolve, 0));
  fixture.detectChanges();
}

describe('AdminPage', () => {
  async function render(c: CommunityResponse) {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])] });
    const auth = TestBed.inject(AuthService);
    Object.defineProperty(auth, 'isLoggedIn', { value: () => true });
    Object.defineProperty(auth, 'user', { value: () => ({ id: 5, username: 'me', email: 'e', createdAt: '' }) });
    const fixture = TestBed.createComponent(AdminPage);
    fixture.componentRef.setInput('slug', 'club');
    fixture.detectChanges();
    const http = TestBed.inject(HttpTestingController);
    http.expectOne('/api/communities/club').flush(c);
    await settle(fixture);
    await settle(fixture);
    return { fixture, http, el: fixture.nativeElement as HTMLElement };
  }

  it('offers nothing and calls no admin endpoint to a plain member', async () => {
    const { http, el } = await render(community('PRIVATE', { role: 'MEMBER', status: 'ACTIVE' }));
    expect(el.querySelector('[data-testid="no-access"]')).not.toBeNull();
    http.expectNone('/api/communities/club/members');
    http.expectNone('/api/communities/club/join-requests');
  });

  it('shows the Join requests tab only for a private community, and the danger zone only to the owner', async () => {
    const owner = await render(community('PRIVATE', { role: 'OWNER', status: 'ACTIVE' }));
    owner.http.expectOne('/api/communities/club/members').flush([{ username: 'boss', role: 'OWNER', since: '2026-06-01T00:00:00Z' }]);
    await settle(owner.fixture);
    expect(owner.el.querySelector('#tab-requests')).not.toBeNull();
    expect(owner.el.querySelector('[data-testid="delete-community"]')).not.toBeNull();
    TestBed.resetTestingModule();

    const admin = await render(community('PUBLIC', { role: 'ADMIN', status: 'ACTIVE' }));
    admin.http.expectOne('/api/communities/club/members').flush([]);
    await settle(admin.fixture);
    expect(admin.el.querySelector('#tab-requests')).toBeNull();
    expect(admin.el.querySelector('[data-testid="delete-community"]')).toBeNull();
  });

  it('only the owner gets the role dropdown; an admin can remove plain members but not other admins', async () => {
    const { http, fixture, el } = await render(community('PUBLIC', { role: 'ADMIN', status: 'ACTIVE' }));
    http.expectOne('/api/communities/club/members').flush([
      { username: 'boss', role: 'OWNER', since: '2026-06-01T00:00:00Z' },
      { username: 'other_admin', role: 'ADMIN', since: '2026-06-01T00:00:00Z' },
      { username: 'plain', role: 'MEMBER', since: '2026-06-01T00:00:00Z' },
    ]);
    await settle(fixture);
    expect(el.querySelectorAll('select')).toHaveLength(0);
    const removes = Array.from(el.querySelectorAll('button')).map((b) => b.getAttribute('aria-label'));
    expect(removes).toContain('Remove plain');
    expect(removes).not.toContain('Remove other_admin');
    expect(removes).not.toContain('Remove boss');
  });
});
