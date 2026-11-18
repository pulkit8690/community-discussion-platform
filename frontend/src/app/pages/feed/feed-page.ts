import { Component, computed, input } from '@angular/core';

import { rxResource } from '@angular/core/rxjs-interop';
import { inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { FeedApi } from '../../api/feed-api';
import { TimeAgo } from '../../components/time-ago';
import { AuthService } from '../../core/auth.service';
import { describeError } from '../../core/problem';

const PAGE_SIZE = 20; // the shape the server caches

/**
 * Popular: the hot feed across every PUBLIC community (GET /api/popular). Home: for a signed-in person the hot posts of the
 * communities they joined (GET /api/feed/home); when they joined none the server answers with the public feed and
 * personalised=false, and the page says so. A visitor who is not signed in gets the public feed. The page number lives in the
 * URL (?page=N).
 */
@Component({
  selector: 'app-feed-page',
  imports: [RouterLink, TimeAgo],
  styleUrl: './feed-page.css',
  template: `
    <h1>{{ mode() === 'popular' ? 'Popular' : 'Home' }}</h1>
    <p class="muted">
      @if (mode() === 'home' && auth.isLoggedIn() && (!feed.hasValue() || personalised())) {
        The hottest posts of the last 7 days from your communities.
      } @else {
        The hottest posts of the last 7 days across all public communities.
      }
    </p>
    @if (mode() === 'home' && !auth.isLoggedIn()) {
      <p class="note" data-testid="home-note-anonymous">
        You are looking at the public feed. <a routerLink="/login">Log in</a> to see posts from the communities you join.
      </p>
    } @else if (mode() === 'home' && feed.hasValue() && !personalised()) {
      <p class="note" data-testid="home-note-fallback">
        You have not joined any community yet, so this is the public feed. Join some from
        <a routerLink="/communities">All communities</a> and they will show up here.
      </p>
    } @else if (mode() === 'home' && feed.hasValue()) {
      <p class="note" data-testid="home-note-personal">Posts from the communities you joined.</p>
    }

    @if (errorText(); as message) {
      <div class="alert" role="alert"><p>{{ message }}</p></div>
      <button class="btn btn--quiet" type="button" (click)="feed.reload()">Try again</button>
    } @else if (feed.hasValue()) {
      @let f = feed.value();
      @if (f.items.length === 0) {
        <div class="empty" data-testid="empty-feed">
          @if (pageNumber() === 0) {
            <p><strong>Nothing has been posted this week.</strong></p>
            <p class="muted">Posts older than 7 days are not listed here; they stay reachable by their direct link.</p>
            <p><a class="btn btn--small" routerLink="/communities">Pick a community and post something</a></p>
          } @else {
            <p><strong>No posts on this page.</strong></p>
            <p><a [routerLink]="path()">Back to the first page</a></p>
          }
        </div>
      } @else {
        <ol class="feed" aria-label="Posts, hottest first" data-testid="popular-feed">
          @for (item of f.items; track item.id) {
            <li class="post-card">
              <div class="post-card__score"><span class="visually-hidden">Score: </span>{{ item.score }}</div>
              <div class="post-card__main">
                <h2 class="post-card__title"><a [routerLink]="['/posts', item.id]">{{ item.title }}</a></h2>
                <p class="post-card__preview">{{ item.bodyPreview.length >= 200 ? item.bodyPreview.trimEnd() + '…' : item.bodyPreview }}</p>
                <p class="post-card__meta">
                  <a [routerLink]="['/c', item.communitySlug]">c/{{ item.communitySlug }}</a> · u/{{ item.authorName }} ·
                  <app-time-ago [iso]="item.createdAt" /> ·
                  <a [routerLink]="['/posts', item.id]">{{ item.commentCount }} {{ item.commentCount === 1 ? 'comment' : 'comments' }}</a>
                </p>
              </div>
            </li>
          }
        </ol>
      }
      @if (pageNumber() > 0 || f.hasNext) {
        <nav class="pager" aria-label="Feed pages">
          @if (pageNumber() > 0) {
            <a class="btn btn--quiet" [routerLink]="path()" [queryParams]="pageParams(pageNumber() - 1)">Previous</a>
          } @else {
            <span class="pager__spacer"></span>
          }
          <span class="muted">Page {{ pageNumber() + 1 }}</span>
          @if (f.hasNext) {
            <a class="btn btn--quiet" [routerLink]="path()" [queryParams]="pageParams(pageNumber() + 1)">Next</a>
          } @else {
            <span class="pager__spacer"></span>
          }
        </nav>
      }
    } @else {
      <ol class="feed feed--loading" aria-hidden="true" data-testid="feed-loading">
        @for (n of skeleton; track n) {
          <li class="post-card post-card--skeleton"><div class="skeleton skeleton--score"></div><div class="skeleton-lines"><div class="skeleton skeleton--title"></div><div class="skeleton skeleton--text"></div></div></li>
        }
      </ol>
      <p class="visually-hidden" role="status">Loading the feed…</p>
    }
  `,
})
export class FeedPage {
  private readonly api = inject(FeedApi);
  protected readonly auth = inject(AuthService);

  /** Route data: 'home' or 'popular'. */
  readonly mode = input<'home' | 'popular'>('home');
  readonly page = input<string | undefined>(undefined);

  protected readonly skeleton = [1, 2, 3, 4];
  protected readonly pageNumber = computed(() => {
    const n = Number.parseInt(this.page() ?? '0', 10);
    return Number.isInteger(n) && n > 0 ? n : 0;
  });
  protected readonly path = computed(() => (this.mode() === 'popular' ? '/popular' : '/'));

  protected readonly feed = rxResource({
    params: () => ({ page: this.pageNumber(), home: this.mode() === 'home' && this.auth.isLoggedIn() }),
    stream: ({ params }) => (params.home ? this.api.home(params.page, PAGE_SIZE) : this.api.popular(params.page, PAGE_SIZE)),
  });

  /** True unless the server said the signed-in person joined nothing and sent the public feed instead. */
  protected readonly personalised = computed(() => {
    const value = this.feed.hasValue() ? this.feed.value() : null;
    return value !== null && 'personalised' in value ? value.personalised : false;
  });

  protected readonly errorText = computed(() => {
    const e = this.feed.error();
    return e === undefined ? null : describeError(e).summary;
  });

  protected pageParams(page: number): { page: number | null } {
    return { page: page > 0 ? page : null };
  }
}
