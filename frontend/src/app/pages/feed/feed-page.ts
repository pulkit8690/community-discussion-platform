import { Component, computed, inject, input, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Observable, map, tap } from 'rxjs';
import { FeedApi, FeedPeriodName, FeedSortName, usesPeriod } from '../../api/feed-api';
import { FEED_PAGE_SIZE, FeedList, FeedPageResult } from '../../components/feed-list';
import { SortBar, parsePeriod, parseSort } from '../../components/sort-bar';
import { AuthService } from '../../core/auth.service';

/**
 * Popular: the feed across every PUBLIC community (GET /api/popular). Home: for a signed-in person the posts of the communities
 * they joined (GET /api/feed/home); when they joined none the server answers with the public feed and personalised=false, and
 * the page says so. A visitor who is not signed in gets the public feed. The sort and time filter are in the URL (?sort=&t=);
 * the list scrolls without end (see FeedList).
 */
@Component({
  selector: 'app-feed-page',
  imports: [RouterLink, FeedList, SortBar],
  styleUrl: './feed-page.css',
  template: `
    <h1>{{ mode() === 'popular' ? 'Popular' : 'Home' }}</h1>
    <p class="muted">
      @if (isHome() && auth.isLoggedIn() && personalised() !== false) {
        Posts from your communities.
      } @else {
        Posts from all public communities.
      }
    </p>
    @if (mode() === 'home' && !auth.isLoggedIn()) {
      <p class="note" data-testid="home-note-anonymous">
        You are looking at the public feed. <a routerLink="/login">Log in</a> to see posts from the communities you join.
      </p>
    } @else if (isHome() && personalised() === false) {
      <p class="note" data-testid="home-note-fallback">
        You have not joined any community yet, so this is the public feed. Join some from
        <a routerLink="/communities">All communities</a> and they will show up here.
      </p>
    } @else if (isHome() && personalised() === true) {
      <p class="note" data-testid="home-note-personal">Posts from the communities you joined.</p>
    }

    <app-sort-bar [sort]="currentSort()" [period]="currentPeriod()" (changed)="choose($event.sort, $event.period)" />

    <app-feed-list [source]="source()" [resetKey]="resetKey()" [showCommunity]="true" [ariaLabel]="'Posts, ' + currentSort()">
      <p><strong>Nothing has been posted in this window.</strong></p>
      <p class="muted">Hot, Rising and the default time filters only look at recent posts; try New, or a longer time filter.</p>
      <p><a class="btn btn--small" routerLink="/communities">Pick a community and post something</a></p>
    </app-feed-list>
  `,
})
export class FeedPage {
  private readonly api = inject(FeedApi);
  private readonly router = inject(Router);
  protected readonly auth = inject(AuthService);

  /** Route data: 'home' or 'popular'. */
  readonly mode = input<'home' | 'popular'>('home');
  /** From the URL: ?sort= and ?t= (anything unknown means the default). */
  readonly sort = input<string | undefined>(undefined);
  readonly t = input<string | undefined>(undefined);

  protected readonly currentSort = computed<FeedSortName>(() => parseSort(this.sort()));
  protected readonly currentPeriod = computed<FeedPeriodName>(() => parsePeriod(this.t()));
  protected readonly isHome = computed(() => this.mode() === 'home' && this.auth.isLoggedIn());

  /** null until the first Home page arrived, then what the server said: personal feed, or the public fallback. */
  protected readonly personalised = signal<boolean | null>(null);

  protected readonly resetKey = computed(() => `${this.mode()}|${this.isHome()}|${this.currentSort()}|${this.currentPeriod()}`);

  protected readonly source = computed(() => {
    const sort = this.currentSort();
    const period = this.currentPeriod();
    const home = this.isHome();
    return (page: number): Observable<FeedPageResult> => {
      if (!home) {
        return this.api.popular(page, FEED_PAGE_SIZE, sort, period);
      }
      return this.api.home(page, FEED_PAGE_SIZE, sort, period).pipe(
        tap((r) => page === 0 && this.personalised.set(r.personalised)),
        map((r): FeedPageResult => r),
      );
    };
  });

  protected choose(sort: FeedSortName, period: FeedPeriodName): void {
    void this.router.navigate([], {
      queryParams: { sort: sort === 'hot' ? null : sort, t: usesPeriod(sort) && period !== 'day' ? period : null },
    });
  }
}
