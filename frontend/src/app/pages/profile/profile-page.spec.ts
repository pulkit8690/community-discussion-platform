import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { describe, expect, it } from 'vitest';
import { ProfilePage } from './profile-page';

async function settle(fixture: { detectChanges(): void }): Promise<void> {
  await new Promise((resolve) => setTimeout(resolve, 0));
  fixture.detectChanges();
}

describe('ProfilePage', () => {
  function render(username = 'ana') {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])] });
    const fixture = TestBed.createComponent(ProfilePage);
    fixture.componentRef.setInput('username', username);
    fixture.detectChanges();
    return { fixture, http: TestBed.inject(HttpTestingController), el: fixture.nativeElement as HTMLElement };
  }
  const profile = { username: 'ana', createdAt: '2026-05-01T00:00:00Z', postKarma: 10, commentKarma: 5, totalKarma: 15 };

  it('shows a clear no-such-user state for a 404', async () => {
    const { fixture, http, el } = render('ghost');
    http.expectOne('/api/users/ghost').flush({ detail: 'User not found.' }, { status: 404, statusText: 'Not Found' });
    await settle(fixture);
    expect(el.querySelector('[data-testid="user-not-found"]')?.textContent).toContain('No such user');
  });

  it('shows karma and the posts tab, then loads comments only when that tab is opened', async () => {
    const { fixture, http, el } = render();
    http.expectOne('/api/users/ana').flush(profile);
    await settle(fixture);
    expect(el.querySelector('[data-testid="total-karma"]')?.textContent).toBe('15');
    http.expectOne('/api/users/ana/posts?page=0').flush({
      items: [{ id: 1, title: 'A post', bodyPreview: 'x', score: 3, communitySlug: 'java', createdAt: '2026-06-01T00:00:00Z', commentCount: 0 }],
      page: 0, size: 20, hasNext: true,
    });
    await settle(fixture);
    expect(el.querySelector('[data-testid="user-posts"]')?.textContent).toContain('A post');
    http.expectNone('/api/users/ana/comments?page=0');
    (el.querySelector('#tab-comments') as HTMLButtonElement).click();
    await settle(fixture);
    http.expectOne('/api/users/ana/comments?page=0').flush({
      items: [{ id: 2, postId: 1, postTitle: 'A post', preview: 'nice', score: 1, communitySlug: 'java', createdAt: '2026-06-01T00:00:00Z' }],
      page: 0, size: 20, hasNext: false,
    });
    await settle(fixture);
    expect(el.querySelector('[data-testid="user-comments"]')?.textContent).toContain('nice');
  });

  it('shows an empty state for a user with no visible posts', async () => {
    const { fixture, http, el } = render();
    http.expectOne('/api/users/ana').flush(profile);
    await settle(fixture);
    http.expectOne('/api/users/ana/posts?page=0').flush({ items: [], page: 0, size: 20, hasNext: false });
    await settle(fixture);
    expect(el.querySelector('[data-testid="no-posts"]')).not.toBeNull();
  });
});
