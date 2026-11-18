import { HttpErrorResponse } from '@angular/common/http';
import { Component, computed, effect, inject, input } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { CommunitiesApi } from '../../api/communities-api';
import { FeedApi, FeedPeriodName, FeedSortName, usesPeriod } from '../../api/feed-api';
import { CommunityCard } from '../../components/community-card';
import { FEED_PAGE_SIZE, FeedList } from '../../components/feed-list';
import { MembershipButton } from '../../components/membership-button';
import { PostComposer } from '../../components/post-composer';
import { SortBar, parsePeriod, parseSort } from '../../components/sort-bar';
import { AuthService } from '../../core/auth.service';

/**
 * A community: header, the right-hand card, the post composer and the feed with its sort dropdown and infinite scroll. The sort
 * and time filter live in the URL (?sort=&t=). A private community the person has not joined shows the locked page (decided
 * from their own membership row, so no feed request is made for it).
 */
@Component({
  selector: 'app-community-page',
  imports: [RouterLink, PostComposer, CommunityCard, MembershipButton, FeedList, SortBar],
  templateUrl: './community-page.html',
  styleUrl: './community-page.css',
})
export class CommunityPage {
  private readonly api = inject(FeedApi);
  private readonly communitiesApi = inject(CommunitiesApi);
  private readonly router = inject(Router);
  protected readonly auth = inject(AuthService);

  /** Bound from the :slug route parameter. */
  readonly slug = input.required<string>();
  /** Bound from ?sort= and ?t= (a string, or absent). */
  readonly sort = input<string | undefined>(undefined);
  readonly t = input<string | undefined>(undefined);

  protected readonly currentSort = computed<FeedSortName>(() => parseSort(this.sort()));
  protected readonly currentPeriod = computed<FeedPeriodName>(() => parsePeriod(this.t()));

  protected readonly community = rxResource({
    params: () => ({ slug: this.slug(), user: this.auth.user()?.id ?? null }),
    stream: ({ params }) => this.communitiesApi.get(params.slug),
  });

  /** A private community whose ACTIVE member the person is not: the locked page, and no feed request at all. */
  protected readonly locked = computed(() => {
    const c = this.community.hasValue() ? this.community.value() : null;
    return c !== null && c.visibility === 'PRIVATE' && c.myMembership?.status !== 'ACTIVE';
  });

  protected readonly pending = computed(() => {
    const c = this.community.hasValue() ? this.community.value() : null;
    return c?.myMembership?.status === 'PENDING';
  });

  protected readonly resetKey = computed(
    () => `${this.slug()}|${this.currentSort()}|${this.currentPeriod()}|${this.auth.user()?.id ?? 'anon'}`,
  );

  protected readonly source = computed(() => {
    const slug = this.slug();
    const sort = this.currentSort();
    const period = this.currentPeriod();
    return (page: number) => this.api.feed(slug, page, FEED_PAGE_SIZE, sort, period);
  });

  constructor() {
    // an unknown or deleted community shows the not-found page and keeps the address
    effect(() => {
      const error = this.community.error();
      if (error instanceof HttpErrorResponse && error.status === 404) {
        void this.router.navigateByUrl('/not-found', { skipLocationChange: true });
      }
    });
  }

  /** After a join, a leave or a cancelled request: the card, the locked state and the feed all depend on the membership. */
  protected membershipChanged(): void {
    this.community.reload();
  }

  protected choose(sort: FeedSortName, period: FeedPeriodName): void {
    void this.router.navigate([], {
      queryParams: { sort: sort === 'hot' ? null : sort, t: usesPeriod(sort) && period !== 'day' ? period : null },
    });
  }
}
