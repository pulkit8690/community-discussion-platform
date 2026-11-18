import { Component, computed, inject, input } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { SearchApi } from '../../api/search-api';
import { AnswerCard } from '../../components/answer-card';
import { TimeAgo } from '../../components/time-ago';
import { describeError } from '../../core/problem';

/** The server's rule for a query: 2 to 200 characters after trimming. */
export const MIN_QUERY_LENGTH = 2;

/**
 * Search results for /search?q=. The small indicator says which path served them: "semantic" (vector search) or
 * "keyword" (the MySQL full-text fallback, used when the model, the breaker or Qdrant is unavailable). The query lives in the URL.
 */
@Component({
  selector: 'app-search-page',
  imports: [RouterLink, TimeAgo, AnswerCard],
  templateUrl: './search-page.html',
  styleUrl: './search-page.css',
})
export class SearchPage {
  private readonly api = inject(SearchApi);

  /** Bound from the ?q= query parameter. */
  readonly q = input<string | undefined>(undefined);

  protected readonly query = computed(() => (this.q() ?? '').trim());
  protected readonly tooShort = computed(() => this.query().length < MIN_QUERY_LENGTH);

  protected readonly search = rxResource({
    params: () => (this.tooShort() ? undefined : { q: this.query() }),
    stream: ({ params }) => this.api.search(params.q),
  });

  protected readonly errorView = computed(() => {
    const error = this.search.error();
    return error === undefined ? null : describeError(error);
  });

  /** Previews are cut at 200 characters on the server; hint that there is more. */
  protected previewText(preview: string): string {
    return preview.length >= 200 ? `${preview.trimEnd()}…` : preview;
  }
}
