import { HttpErrorResponse } from '@angular/common/http';
import { Component, computed, effect, inject, input } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { FeedApi } from '../../api/feed-api';
import { PostComposer } from '../../components/post-composer';
import { TimeAgo } from '../../components/time-ago';
import { describeError } from '../../core/problem';

/** The feed is always requested at this size: it is the shape the server caches. */
export const FEED_SIZE = 20;

/** A community's hot feed. The page number lives in the URL (?page=N), so back, forward and sharing all work. */
@Component({
  selector: 'app-community-page',
  imports: [RouterLink, PostComposer, TimeAgo],
  templateUrl: './community-page.html',
  styleUrl: './community-page.css',
})
export class CommunityPage {
  private readonly api = inject(FeedApi);
  private readonly router = inject(Router);

  /** Bound from the :slug route parameter. */
  readonly slug = input.required<string>();
  /** Bound from the ?page= query parameter (a string, or absent). */
  readonly page = input<string | undefined>(undefined);

  protected readonly pageNumber = computed(() => {
    const n = Number.parseInt(this.page() ?? '0', 10);
    return Number.isInteger(n) && n > 0 ? n : 0;
  });

  protected readonly feed = rxResource({
    params: () => ({ slug: this.slug(), page: this.pageNumber() }),
    stream: ({ params }) => this.api.feed(params.slug, params.page, FEED_SIZE),
  });

  protected readonly errorView = computed(() => {
    const error = this.feed.error();
    return error === undefined ? null : describeError(error);
  });

  constructor() {
    // an unknown community shows the not-found page and keeps the address
    effect(() => {
      const error = this.feed.error();
      if (error instanceof HttpErrorResponse && error.status === 404) {
        void this.router.navigateByUrl('/not-found', { skipLocationChange: true });
      }
    });
  }

  /** The query params for a link to another page; page 0 is the clean URL. */
  protected pageParams(page: number): { page: number | null } {
    return { page: page > 0 ? page : null };
  }

  /** Previews are cut at 200 characters on the server; hint that there is more. */
  protected previewText(preview: string): string {
    return preview.length >= 200 ? `${preview.trimEnd()}…` : preview;
  }
}
