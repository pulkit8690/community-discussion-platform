import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { AnswerResponse } from '../api/api-types';
import { AnswerCard } from './answer-card';
import { splitAnswer } from './answer-text';

const ANSWERED: AnswerResponse = {
  status: 'ANSWERED',
  answer: 'Use a short TTL [1] and invalidate on write [2]. Unknown [9] stays text.',
  sources: [
    { n: 1, postId: 7, title: 'Stale pages and TTLs', communitySlug: 'databases', authorName: 'seed_ana', createdAt: '2026-06-01T12:00:00Z' },
    { n: 2, postId: 9, title: 'Invalidate on write', communitySlug: 'backend', authorName: 'seed_bo', createdAt: '2026-06-02T12:00:00Z' },
  ],
  cached: false,
  model: 'm',
};

describe('splitAnswer', () => {
  it('turns only real source numbers into citations and keeps everything else as text', () => {
    expect(splitAnswer('A [1] and B [2][3] c [9].', new Set([1, 2]))).toEqual([
      { kind: 'text', text: 'A ' },
      { kind: 'cite', n: 1 },
      { kind: 'text', text: ' and B ' },
      { kind: 'cite', n: 2 },
      { kind: 'text', text: '[3] c [9].' },
    ]);
  });

  it('handles no markers, an empty answer, and markers at the edges', () => {
    expect(splitAnswer('plain', new Set([1]))).toEqual([{ kind: 'text', text: 'plain' }]);
    expect(splitAnswer('', new Set([1]))).toEqual([]);
    expect(splitAnswer('[1]x[1]', new Set([1]))).toEqual([
      { kind: 'cite', n: 1 },
      { kind: 'text', text: 'x' },
      { kind: 'cite', n: 1 },
    ]);
  });
});

describe('AnswerCard', () => {
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])] });
    http = TestBed.inject(HttpTestingController);
  });

  function open(q: string) {
    const fixture = TestBed.createComponent(AnswerCard);
    fixture.componentRef.setInput('q', q);
    fixture.detectChanges();
    return { fixture, root: fixture.nativeElement as HTMLElement };
  }

  const answerRequests = () => http.match((r) => r.url === '/api/search/answer');

  it('asks once per query and shows a skeleton while the answer is being written', () => {
    const { root } = open('how do I cache a feed');
    const request = http.expectOne((r) => r.url === '/api/search/answer');
    expect(request.request.params.get('q')).toBe('how do I cache a feed');
    expect(root.querySelector('[data-testid="answer-skeleton"]')).not.toBeNull();
    expect(root.querySelector('[data-testid="answer-card"]')).toBeNull();
  });

  it('renders the answer with clickable markers, the AI badge, the sources and the note', async () => {
    const { fixture, root } = open('cache');
    http.expectOne((r) => r.url === '/api/search/answer').flush(ANSWERED);
    await fixture.whenStable();
    fixture.detectChanges();

    expect(root.querySelector('[data-testid="answer-skeleton"]')).toBeNull();
    expect(root.querySelector('[data-testid="answer-badge"]')?.textContent?.trim()).toBe('AI');
    expect(root.querySelector('[data-testid="answer-text"]')?.textContent).toContain('Use a short TTL');
    expect(root.querySelector('[data-testid="answer-text"]')?.textContent).toContain('Unknown [9] stays text.');

    const cites = Array.from(root.querySelectorAll<HTMLAnchorElement>('[data-testid="answer-cite"]'));
    expect(cites.map((c) => c.getAttribute('href'))).toEqual(['#answer-source-1', '#answer-source-2']);

    const sources = Array.from(root.querySelectorAll('[data-testid="answer-source"]'));
    expect(sources).toHaveLength(2);
    expect(sources[0].textContent).toContain('c/databases');
    expect(sources[0].textContent).toContain('Stale pages and TTLs');
    expect(sources[0].textContent).toContain('u/seed_ana');
    expect(sources[0].querySelector('a.source__title')?.getAttribute('href')).toBe('/posts/7');
    expect(sources[1].querySelector('a.chip')?.getAttribute('href')).toBe('/c/backend');
    expect(root.querySelector('[data-testid="answer-note"]')?.textContent).toContain('AI-generated, check the sources');
  });

  it('clicking a marker highlights its source', async () => {
    const { fixture, root } = open('cache');
    http.expectOne((r) => r.url === '/api/search/answer').flush(ANSWERED);
    await fixture.whenStable();
    fixture.detectChanges();

    root.querySelectorAll<HTMLAnchorElement>('[data-testid="answer-cite"]')[1].click();
    fixture.detectChanges();
    const sources = root.querySelectorAll('[data-testid="answer-source"]');
    expect(sources[1].classList.contains('source--active')).toBe(true);
    expect(sources[0].classList.contains('source--active')).toBe(false);
  });

  it('never turns model text into HTML', async () => {
    const { fixture, root } = open('cache');
    http.expectOne((r) => r.url === '/api/search/answer').flush({
      ...ANSWERED,
      answer: 'Bad <img src=x onerror=alert(1)> <b>bold</b> [1].',
      sources: [{ ...ANSWERED.sources[0], title: '<script>alert(1)</script>' }],
    } satisfies AnswerResponse);
    await fixture.whenStable();
    fixture.detectChanges();

    expect(root.querySelector('[data-testid="answer-text"] img')).toBeNull();
    expect(root.querySelector('[data-testid="answer-text"] b')).toBeNull();
    expect(root.querySelector('[data-testid="answer-text"]')?.textContent).toContain('<img src=x onerror=alert(1)>');
    expect(root.querySelector('script')).toBeNull();
    expect(root.querySelector('.source__title')?.textContent).toBe('<script>alert(1)</script>');
  });

  it('shows a friendly empty state for NO_ANSWER', async () => {
    const { fixture, root } = open('xyzzy');
    http.expectOne((r) => r.url === '/api/search/answer').flush({ status: 'NO_ANSWER', answer: null, sources: [], cached: false, model: 'm' });
    await fixture.whenStable();
    fixture.detectChanges();
    expect(root.querySelector('[data-testid="answer-empty"]')?.textContent).toContain('do not clearly answer');
    expect(root.querySelector('[data-testid="answer-card"]')).toBeNull();
  });

  it.each(['UNAVAILABLE', 'DISABLED'] as const)('shows no card at all for %s', async (status) => {
    const { fixture, root } = open('cache');
    http.expectOne((r) => r.url === '/api/search/answer').flush({ status, answer: null, sources: [], cached: false, model: null });
    await fixture.whenStable();
    fixture.detectChanges();
    expect(root.textContent?.trim()).toBe('');
  });

  it('shows no card, and no error, for a 429, a 500 or a network failure', async () => {
    for (const failure of [
      { body: { title: 'Rate limited' }, init: { status: 429, statusText: 'Too Many Requests' } },
      { body: { title: 'x' }, init: { status: 500, statusText: 'Server Error' } },
      { body: null, init: { status: 0, statusText: 'Unknown' } },
    ]) {
      const { fixture, root } = open('cache');
      http.expectOne((r) => r.url === '/api/search/answer').flush(failure.body, failure.init);
      await fixture.whenStable();
      fixture.detectChanges();
      expect(root.textContent?.trim()).toBe('');
      expect(root.querySelector('[role="alert"]')).toBeNull();
    }
  });

  it('treats an ANSWERED response without usable sources as no card', async () => {
    const { fixture, root } = open('cache');
    http.expectOne((r) => r.url === '/api/search/answer').flush({ ...ANSWERED, sources: [] });
    await fixture.whenStable();
    fixture.detectChanges();
    expect(root.querySelector('[data-testid="answer-card"]')).toBeNull();
  });

  it('cancels the in-flight request when the query changes, and asks again for the new one', () => {
    const { fixture } = open('first question');
    const first = http.expectOne((r) => r.url === '/api/search/answer');
    fixture.componentRef.setInput('q', 'second question');
    fixture.detectChanges();
    expect(first.cancelled).toBe(true);
    const second = http.expectOne((r) => r.url === '/api/search/answer');
    expect(second.request.params.get('q')).toBe('second question');
  });

  it('cancels the in-flight request when the page is left', () => {
    const { fixture } = open('leaving');
    const request = http.expectOne((r) => r.url === '/api/search/answer');
    fixture.destroy();
    expect(request.cancelled).toBe(true);
    expect(answerRequests()).toHaveLength(0);
  });

  it('does not ask again when nothing changed', () => {
    const { fixture } = open('stable');
    http.expectOne((r) => r.url === '/api/search/answer');
    fixture.componentRef.setInput('q', 'stable');
    fixture.detectChanges();
    expect(answerRequests()).toHaveLength(0);
  });
});
