import { Component, computed, inject, input, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { catchError, map, of } from 'rxjs';
import { AnswerResponse } from '../api/api-types';
import { SearchApi } from '../api/search-api';
import { splitAnswer } from './answer-text';
import { TimeAgo } from './time-ago';

/**
 * The "Summary" card on /search: an AI-written answer built from public posts, with clickable [1] [2] markers and a
 * Sources list. It asks for its answer only when the query changes (a submitted search, because the query lives in the
 * URL), and the in-flight request is cancelled when the query changes or the page is left. It never blocks the normal
 * results: those load on their own. Any failure, a 429, or a status other than ANSWERED / NO_ANSWER renders nothing.
 */
@Component({
  selector: 'app-answer-card',
  imports: [RouterLink, TimeAgo],
  templateUrl: './answer-card.html',
  styleUrl: './answer-card.css',
})
export class AnswerCard {
  private readonly api = inject(SearchApi);

  /** The trimmed query, at least 2 characters (the page does not render this card otherwise). */
  readonly q = input.required<string>();

  /** The source number to highlight after a marker was clicked. */
  protected readonly highlighted = signal<number | null>(null);

  protected readonly answer = rxResource({
    params: () => ({ q: this.q() }),
    stream: ({ params }) =>
      this.api.answer(params.q).pipe(
        map((response): AnswerResponse | null => response),
        catchError(() => of(null)), // 429, 5xx, network: just no card
      ),
  });

  protected readonly loading = computed(() => this.answer.isLoading());
  protected readonly value = computed(() => (this.answer.hasValue() ? this.answer.value() : null));
  protected readonly answered = computed(() => {
    const v = this.value();
    return v !== null && v.status === 'ANSWERED' && !!v.answer && v.sources.length > 0 ? v : null;
  });
  protected readonly noAnswer = computed(() => this.value()?.status === 'NO_ANSWER');

  protected readonly parts = computed(() => {
    const a = this.answered();
    return a === null ? [] : splitAnswer(a.answer!, new Set(a.sources.map((s) => s.n)));
  });

  protected sourceId(n: number): string {
    return `answer-source-${n}`;
  }

  /** Scrolls to the source and highlights it (the link itself is a plain #anchor, so it also works without this). */
  protected jump(event: Event, n: number): void {
    event.preventDefault();
    this.highlighted.set(n);
    const el = document.getElementById(this.sourceId(n));
    el?.scrollIntoView?.({ behavior: 'smooth', block: 'nearest' });
    el?.focus?.({ preventScroll: true });
  }
}
