import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { vi } from 'vitest';
import { SearchResponse } from '../../api/api-types';
import { SearchBox } from '../../components/search-box';
import { SearchPage } from './search-page';

const RESULT = {
  id: 7, title: 'Stale pages and TTLs', bodyPreview: 'Sorting by score <b>not bold</b>', score: 3, communitySlug: 'databases',
  authorName: 'seed_ana', createdAt: '2026-06-01T12:00:00Z', commentCount: 2, similarity: 0.42,
};

describe('SearchPage', () => {
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])] });
    http = TestBed.inject(HttpTestingController);
  });

  function open(q: string | undefined) {
    const fixture = TestBed.createComponent(SearchPage);
    fixture.componentRef.setInput('q', q);
    fixture.detectChanges();
    return { fixture, root: fixture.nativeElement as HTMLElement };
  }

  it('asks for nothing and shows a hint when the query is shorter than 2 characters', async () => {
    const { fixture, root } = open(' a ');
    await fixture.whenStable();
    http.expectNone((r) => r.url === '/api/search');
    expect(root.querySelector('[data-testid="search-hint"]')).not.toBeNull();
  });

  it('shows results as text, with the semantic indicator for the vector path', async () => {
    const { fixture, root } = open('cache a feed');
    const request = http.expectOne((r) => r.url === '/api/search');
    expect(request.request.params.get('q')).toBe('cache a feed');
    request.flush({ results: [RESULT], servedBy: 'vector' } satisfies SearchResponse);
    await fixture.whenStable();

    expect(root.querySelector('[data-testid="served-by"]')?.textContent?.trim()).toBe('semantic');
    expect(root.querySelector('[data-testid="search-count"]')?.textContent).toContain('1 result');
    expect(root.querySelector('.result__title a')?.getAttribute('href')).toBe('/posts/7');
    expect(root.querySelector('.result__meta')?.textContent).toContain('c/databases');
    expect(root.querySelector('.result__meta')?.textContent).toContain('u/seed_ana');
    expect(root.querySelector('.result__preview')?.innerHTML).not.toContain('<b>'); // user text is escaped
  });

  it('says so when the keyword fallback served the results', async () => {
    const { fixture, root } = open('cache a feed');
    http.expectOne((r) => r.url === '/api/search').flush({ results: [RESULT], servedBy: 'fulltext' } satisfies SearchResponse);
    await fixture.whenStable();
    expect(root.querySelector('[data-testid="served-by"]')?.textContent?.trim()).toBe('keyword fallback');
  });

  it('has an empty state and an error state with retry', async () => {
    const { fixture, root } = open('nothing here');
    http.expectOne((r) => r.url === '/api/search').flush({ results: [], servedBy: 'fulltext' } satisfies SearchResponse);
    await fixture.whenStable();
    expect(root.querySelector('[data-testid="search-empty"]')).not.toBeNull();

    const failing = open('boom');
    http.expectOne((r) => r.url === '/api/search').flush({ title: 'x' }, { status: 500, statusText: 'Server Error' });
    await failing.fixture.whenStable();
    expect(failing.root.querySelector('[role="alert"]')?.textContent).toContain('server had a problem');
    expect(Array.from(failing.root.querySelectorAll('button')).some((b) => b.textContent?.includes('Try again'))).toBe(true);
  });
});

describe('SearchBox', () => {
  it('goes to /search?q= with the trimmed text, and ignores an empty box', async () => {
    TestBed.configureTestingModule({ providers: [provideRouter([])] });
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    const fixture = TestBed.createComponent(SearchBox);
    fixture.detectChanges();
    const input = (fixture.nativeElement as HTMLElement).querySelector<HTMLInputElement>('input')!;
    const form = (fixture.nativeElement as HTMLElement).querySelector('form')!;

    form.dispatchEvent(new Event('submit', { cancelable: true }));
    expect(navigate).not.toHaveBeenCalled();

    input.value = '  how do I cache a feed  ';
    input.dispatchEvent(new Event('input'));
    form.dispatchEvent(new Event('submit', { cancelable: true }));
    expect(navigate).toHaveBeenCalledWith(['/search'], { queryParams: { q: 'how do I cache a feed' } });
  });
});
