import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { describe, expect, it } from 'vitest';
import { CommunityResponse, Membership, Visibility } from '../api/api-types';
import { AuthService } from '../core/auth.service';
import { MembershipButton, membershipState } from './membership-button';

function community(visibility: Visibility, mine: Membership | null): CommunityResponse {
  return {
    id: 1, slug: 'club', name: 'Club', description: null, createdAt: '2026-06-01T00:00:00Z', ownerId: 9, ownerName: 'boss',
    visibility, memberCount: 3, admins: ['boss'], myMembership: mine,
  };
}

describe('membershipState', () => {
  it('maps the caller membership row to the state the button shows', () => {
    expect(membershipState(community('PUBLIC', null), false)).toBe('anonymous');
    expect(membershipState(community('PRIVATE', null), true)).toBe('none');
    expect(membershipState(community('PRIVATE', { role: 'MEMBER', status: 'PENDING' }), true)).toBe('pending');
    expect(membershipState(community('PUBLIC', { role: 'MEMBER', status: 'ACTIVE' }), true)).toBe('member');
    expect(membershipState(community('PUBLIC', { role: 'ADMIN', status: 'ACTIVE' }), true)).toBe('member');
    expect(membershipState(community('PUBLIC', { role: 'OWNER', status: 'ACTIVE' }), true)).toBe('owner');
  });
});

describe('MembershipButton', () => {
  function render(c: CommunityResponse, loggedIn = true) {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])] });
    const auth = TestBed.inject(AuthService);
    Object.defineProperty(auth, 'isLoggedIn', { value: () => loggedIn });
    const fixture = TestBed.createComponent(MembershipButton);
    fixture.componentRef.setInput('community', c);
    fixture.detectChanges();
    return { fixture, http: TestBed.inject(HttpTestingController), el: fixture.nativeElement as HTMLElement };
  }
  const label = (el: HTMLElement) => el.querySelector('[data-testid="membership-button"]')?.textContent?.trim();

  it('offers Join on a public community and Request to join on a private one', () => {
    expect(label(render(community('PUBLIC', null)).el)).toBe('Join');
    TestBed.resetTestingModule();
    expect(label(render(community('PRIVATE', null)).el)).toBe('Request to join');
  });

  it('shows Joined, Pending and the owner note', () => {
    expect(label(render(community('PUBLIC', { role: 'MEMBER', status: 'ACTIVE' })).el)).toContain('Joined');
    TestBed.resetTestingModule();
    expect(label(render(community('PRIVATE', { role: 'MEMBER', status: 'PENDING' })).el)).toContain('Pending');
    TestBed.resetTestingModule();
    expect(label(render(community('PUBLIC', { role: 'OWNER', status: 'ACTIVE' })).el)).toBe('You own this community');
  });

  it('asks an anonymous visitor to log in instead of calling the server', () => {
    const { el, http } = render(community('PRIVATE', null), false);
    expect(label(el)).toBe('Log in to request to join');
    http.expectNone('/api/communities/club/membership');
  });

  it('PUTs the membership on click, then tells the page and refreshes the sidebar list', () => {
    const { fixture, http, el } = render(community('PRIVATE', null));
    let changed = 0;
    fixture.componentInstance.changed.subscribe(() => changed++);
    (el.querySelector('[data-testid="membership-button"]') as HTMLButtonElement).click();
    http.expectOne({ method: 'PUT', url: '/api/communities/club/membership' }).flush({ role: 'MEMBER', status: 'PENDING' });
    http.expectOne('/api/communities').flush([]); // MyCommunities.refresh()
    expect(changed).toBe(1);
  });

  it('shows the server sentence when leaving is refused', () => {
    const { fixture, http, el } = render(community('PUBLIC', { role: 'MEMBER', status: 'ACTIVE' }));
    (el.querySelector('[data-testid="membership-button"]') as HTMLButtonElement).click();
    http.expectOne({ method: 'DELETE', url: '/api/communities/club/membership' }).flush(
      { detail: 'The owner cannot leave.', status: 409 }, { status: 409, statusText: 'Conflict' });
    fixture.detectChanges();
    expect(el.textContent).toContain('The owner cannot leave.');
  });
});
