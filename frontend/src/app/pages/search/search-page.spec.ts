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

  /** The summary card asks for its own answer; these tests are about the results, so the summary is switched off (DISABLED). */
  function noSummary() {
    http.match((r) => r.url === '/api/search/answer').forEach((r) =>
      r.flush({ status: 'DISABLED', answer: null, sources: [], cached: false, model: null }));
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
    noSummary();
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
    noSummary();
    await fixture.whenStable();
    expect(root.querySelector('[data-testid="served-by"]')?.textContent?.trim()).toBe('keyword fallback');
  });

  it('has an empty state and an error state with retry', async () => {
    const { fixture, root } = open('nothing here');
    http.expectOne((r) => r.url === '/api/search').flush({ results: [], servedBy: 'fulltext' } satisfies SearchResponse);
    noSummary();
    await fixture.whenStable();
    expect(root.querySelector('[data-testid="search-empty"]')).not.toBeNull();

    const failing = open('boom');
    http.expectOne((r) => r.url === '/api/search').flush({ title: 'x' }, { status: 500, statusText: 'Server Error' });
    noSummary();
    await failing.fixture.whenStable();
    expect(failing.root.querySelector('[role="alert"]')?.textContent).toContain('server had a problem');
    expect(Array.from(failing.root.querySelectorAll('button')).some((b) => b.textContent?.includes('Try again'))).toBe(true);
  });
});

describe('SearchPage with the AI summary', () => {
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

  it('asks for the summary and the results independently, once each, for a submitted query', () => {
    open('cache a feed');
    expect(http.match((r) => r.url === '/api/search/answer')).toHaveLength(1);
    expect(http.match((r) => r.url === '/api/search')).toHaveLength(1);
  });

  it('does not ask for a summary for a too-short query', () => {
    open(' a ');
    http.expectNone((r) => r.url === '/api/search/answer');
  });

  it('shows the normal results (and the semantic badge) even while the summary is still loading or has failed', async () => {
    const { fixture, root } = open('cache a feed');
    http.expectOne((r) => r.url === '/api/search').flush({ results: [RESULT], servedBy: 'vector' } satisfies SearchResponse);
    // the summary request is still open, so the page never becomes "stable": let the results render by a macrotask instead
    await new Promise((resolve) => setTimeout(resolve, 0));
    fixture.detectChanges();
    expect(root.querySelector('[data-testid="answer-skeleton"]')).not.toBeNull(); // summary still pending
    expect(root.querySelector('[data-testid="served-by"]')?.textContent?.trim()).toBe('semantic');
    expect(root.querySelectorAll('.result')).toHaveLength(1);

    http.expectOne((r) => r.url === '/api/search/answer').flush({ title: 'x' }, { status: 500, statusText: 'Server Error' });
    await fixture.whenStable();
    fixture.detectChanges();
    expect(root.querySelector('[data-testid="answer-skeleton"]')).toBeNull();
    expect(root.querySelector('[role="alert"]')).toBeNull();
    expect(root.querySelectorAll('.result')).toHaveLength(1);
  });

  it('shows the summary card above the results and leaves the result markup alone', async () => {
    const { fixture, root } = open('cache a feed');
    http.expectOne((r) => r.url === '/api/search').flush({ results: [RESULT], servedBy: 'vector' } satisfies SearchResponse);
    http.expectOne((r) => r.url === '/api/search/answer').flush({
      status: 'ANSWERED', answer: 'Use a TTL [1].', cached: false, model: 'm',
      sources: [{ n: 1, postId: 7, title: RESULT.title, communitySlug: 'databases', authorName: 'seed_ana', createdAt: RESULT.createdAt }],
    });
    await fixture.whenStable();
    fixture.detectChanges();

    const card = root.querySelector('[data-testid="answer-card"]')!;
    const results = root.querySelector('.results')!;
    expect(card.compareDocumentPosition(results) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(root.querySelectorAll('.result')).toHaveLength(1); // the card's sources are not .result rows
    expect(root.querySelector('.result__title a')?.getAttribute('href')).toBe('/posts/7');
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
