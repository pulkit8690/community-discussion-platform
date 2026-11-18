import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Observable, Subject, of, throwError } from 'rxjs';
import { describe, expect, it } from 'vitest';
import { FeedItem } from '../api/api-types';
import { PostStates } from '../core/post-states';
import { FeedList, FeedPageResult, appendUnique } from './feed-list';

const item = (id: number): FeedItem => ({
  id, title: `Post ${id}`, bodyPreview: 'text', score: 1, authorId: 1, authorName: 'ana', communityId: 1,
  createdAt: '2026-06-01T12:00:00Z', commentCount: 0, communitySlug: 'java',
});

async function settle(fixture: { detectChanges(): void }): Promise<void> {
  await new Promise((resolve) => setTimeout(resolve, 0));
  fixture.detectChanges();
}

describe('appendUnique', () => {
  it('skips ids that are already shown (offset paging can repeat a row)', () => {
    expect(appendUnique([item(1), item(2)], [item(2), item(3)]).map((i) => i.id)).toEqual([1, 2, 3]);
  });
});

describe('FeedList', () => {
  function render(source: (page: number) => Observable<FeedPageResult>, key = 'a') {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])] });
    const fixture = TestBed.createComponent(FeedList);
    fixture.componentRef.setInput('source', source);
    fixture.componentRef.setInput('resetKey', key);
    fixture.detectChanges();
    return { fixture, el: fixture.nativeElement as HTMLElement, instance: fixture.componentInstance as unknown as { loadNext(): void } };
  }

  it('shows a skeleton while the first page loads, then the cards', async () => {
    const subject = new Subject<FeedPageResult>();
    const { fixture, el } = render(() => subject);
    expect(el.querySelector('[data-testid="feed-loading"]')).not.toBeNull();
    subject.next({ items: [item(1), item(2)], hasNext: false });
    await settle(fixture);
    expect(el.querySelectorAll('app-post-card')).toHaveLength(2);
    expect(el.querySelector('[data-testid="feed-loading"]')).toBeNull();
    expect(el.querySelector('[data-testid="end-of-feed"]')).not.toBeNull();
  });

  it('loads the next page once, never twice at the same time, and drops duplicates', async () => {
    const pages: number[] = [];
    const second = new Subject<FeedPageResult>();
    const { fixture, el, instance } = render((page) => {
      pages.push(page);
      return page === 0 ? of({ items: [item(1), item(2)], hasNext: true }) : second;
    });
    await settle(fixture);
    expect(pages).toEqual([0]);
    instance.loadNext();
    instance.loadNext(); // a second call while the first is in flight does nothing
    expect(pages).toEqual([0, 1]);
    second.next({ items: [item(2), item(3)], hasNext: false }); // item 2 repeats
    await settle(fixture);
    expect(Array.from(el.querySelectorAll('app-post-card')).map((c) => c.getAttribute('ng-reflect-item') ?? c.querySelector('h2')?.textContent?.trim())).toHaveLength(3);
    expect(el.textContent).toContain('You have reached the end');
    instance.loadNext(); // no next page: nothing more is requested
    expect(pages).toEqual([0, 1]);
  });

  it('starts again from page 0 when the reset key changes', async () => {
    const pages: number[] = [];
    const { fixture, el } = render((page) => {
      pages.push(page);
      return of({ items: [item(10 + pages.length)], hasNext: true });
    });
    await settle(fixture);
    fixture.componentRef.setInput('resetKey', 'b');
    await settle(fixture);
    await settle(fixture);
    expect(pages).toEqual([0, 0]);
    expect(el.querySelectorAll('app-post-card')).toHaveLength(1);
  });

  it('shows the error with Try again and retries the same page', async () => {
    let fail = true;
    const pages: number[] = [];
    const { fixture, el } = render((page) => {
      pages.push(page);
      return fail ? throwError(() => new Error('boom')) : of({ items: [item(1)], hasNext: false });
    });
    await settle(fixture);
    expect(el.querySelector('[role="alert"]')).not.toBeNull();
    fail = false;
    (Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.includes('Try again')) as HTMLButtonElement).click();
    await settle(fixture);
    expect(pages).toEqual([0, 0]);
    expect(el.querySelectorAll('app-post-card')).toHaveLength(1);
  });

  it('shows the projected empty state when there is nothing', async () => {
    const { fixture, el } = render(() => of({ items: [], hasNext: false }));
    await settle(fixture);
    expect(el.querySelector('[data-testid="empty-feed"]')).not.toBeNull();
  });

  it('asks for the states of the posts it showed (Save labels)', async () => {
    const { fixture } = render(() => of({ items: [item(5)], hasNext: false }));
    const states = TestBed.inject(PostStates);
    let asked: number[] = [];
    states.load = (ids: number[]) => void (asked = ids);
    fixture.componentRef.setInput('resetKey', 'again');
    await settle(fixture);
    await settle(fixture);
    expect(asked).toEqual([5]);
    TestBed.inject(HttpTestingController).verify();
  });
});
