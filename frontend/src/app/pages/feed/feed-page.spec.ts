import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { describe, expect, it } from 'vitest';
import { FeedItem } from '../../api/api-types';
import { FeedPage } from './feed-page';

function item(id: number, slug: string): FeedItem {
  return { id, title: 'Post ' + id, bodyPreview: 'text', score: 3, authorId: 1, authorName: 'ana', communityId: 1,
    createdAt: '2026-06-01T12:00:00Z', commentCount: 1, communitySlug: slug };
}

async function settle(fixture: { detectChanges(): void }): Promise<void> {
  await new Promise((resolve) => setTimeout(resolve, 0));
  fixture.detectChanges();
}

describe('FeedPage', () => {
  function render(mode: 'home' | 'popular' = 'home') {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])] });
    const fixture = TestBed.createComponent(FeedPage);
    fixture.componentRef.setInput('mode', mode);
    fixture.detectChanges();
    return { fixture, http: TestBed.inject(HttpTestingController), el: fixture.nativeElement as HTMLElement };
  }

  it('shows a loading skeleton until the feed arrives', async () => {
    const { fixture, http, el } = render();
    expect(el.querySelector('[data-testid="feed-loading"]')).not.toBeNull();
    http.expectOne('/api/popular?page=0&size=20').flush({ items: [item(1, 'java')], page: 0, size: 20, hasNext: false });
    await settle(fixture);
    expect(el.querySelector('[data-testid="feed-loading"]')).toBeNull();
    expect(el.textContent).toContain('c/java');
    expect(el.textContent).toContain('Post 1');
  });

  it('shows an empty state with a way forward when nothing was posted this week', async () => {
    const { fixture, http, el } = render('popular');
    http.expectOne('/api/popular?page=0&size=20').flush({ items: [], page: 0, size: 20, hasNext: false });
    await settle(fixture);
    expect(el.querySelector('[data-testid="empty-feed"]')).not.toBeNull();
    expect(el.querySelector('h1')?.textContent).toBe('Popular');
  });

  it('shows the server problem and a retry button on a failure', async () => {
    const { fixture, http, el } = render();
    http.expectOne('/api/popular?page=0&size=20').flush({ detail: 'boom' }, { status: 500, statusText: 'err' });
    await settle(fixture);
    expect(el.querySelector('[role="alert"]')?.textContent).toContain('server had a problem');
    expect(el.textContent).toContain('Try again');
  });
});
