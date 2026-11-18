import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { describe, expect, it } from 'vitest';
import { AuthService } from '../../core/auth.service';
import { SavedPage } from './saved-page';

async function settle(fixture: { detectChanges(): void }): Promise<void> {
  await new Promise((resolve) => setTimeout(resolve, 0));
  fixture.detectChanges();
}

const item = (type: 'POST' | 'COMMENT', id: number) => ({
  type, savedAt: '2026-06-01T12:00:00Z', id, postId: 7, title: 'Thread title', preview: type === 'COMMENT' ? 'a comment' : '', score: 2,
  communitySlug: 'java', authorName: 'ana', createdAt: '2026-06-01T11:00:00Z', commentCount: 1,
});

describe('SavedPage', () => {
  function render(loggedIn: boolean) {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])] });
    Object.defineProperty(TestBed.inject(AuthService), 'isLoggedIn', { value: () => loggedIn });
    const fixture = TestBed.createComponent(SavedPage);
    fixture.detectChanges();
    return { fixture, http: TestBed.inject(HttpTestingController), el: fixture.nativeElement as HTMLElement };
  }

  it('asks a visitor to log in and makes no request', () => {
    const { http, el } = render(false);
    expect(el.querySelector('[data-testid="saved-login"]')).not.toBeNull();
    http.expectNone((r) => r.url.startsWith('/api/me/saved'));
  });

  it('shows a loading skeleton, then the saved posts and comments', async () => {
    const { fixture, http, el } = render(true);
    expect(el.querySelector('[data-testid="saved-loading"]')).not.toBeNull();
    http.expectOne('/api/me/saved?page=0&size=20').flush({ items: [item('POST', 7), item('COMMENT', 9)], page: 0, size: 20, hasNext: false });
    await settle(fixture);
    expect(el.querySelectorAll('[data-testid="saved-list"] li')).toHaveLength(2);
    expect(el.textContent).toContain('Comment on');
  });

  it('shows the empty state', async () => {
    const { fixture, http, el } = render(true);
    http.expectOne('/api/me/saved?page=0&size=20').flush({ items: [], page: 0, size: 20, hasNext: false });
    await settle(fixture);
    expect(el.querySelector('[data-testid="saved-empty"]')).not.toBeNull();
  });

  it('shows the error with a retry button', async () => {
    const { fixture, http, el } = render(true);
    http.expectOne('/api/me/saved?page=0&size=20').flush({}, { status: 500, statusText: 'err' });
    await settle(fixture);
    expect(el.querySelector('[role="alert"]')?.textContent).toContain('server had a problem');
    expect(el.textContent).toContain('Try again');
  });

  it('unsaving a post calls DELETE and reloads the list', async () => {
    const { fixture, http, el } = render(true);
    http.expectOne('/api/me/saved?page=0&size=20').flush({ items: [item('POST', 7)], page: 0, size: 20, hasNext: false });
    await settle(fixture);
    (el.querySelector('.link-button') as HTMLButtonElement).click();
    http.expectOne({ method: 'DELETE', url: '/api/posts/7/save' }).flush(null, { status: 204, statusText: 'No Content' });
    await settle(fixture);
    http.expectOne('/api/me/saved?page=0&size=20').flush({ items: [], page: 0, size: 20, hasNext: false });
    await settle(fixture);
    expect(el.querySelector('[data-testid="saved-empty"]')).not.toBeNull();
  });
});
