import { Component, computed, inject, input, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { LibraryApi } from '../../api/library-api';
import { TimeAgo } from '../../components/time-ago';
import { AuthService } from '../../core/auth.service';
import { describeError } from '../../core/problem';

const PAGE_SIZE = 20;

/**
 * /saved: the signed-in person's saved posts and comments, newest save first (GET /api/me/saved). Needs a login, so a
 * visitor gets a link to log in that brings them back here, and no request is made. The page number lives in the URL.
 */
@Component({
  selector: 'app-saved-page',
  imports: [RouterLink, TimeAgo],
  styleUrl: './saved-page.css',
  template: `
    <h1>Saved</h1>
    @if (actionError(); as problem) {
      <div class="alert" role="alert"><p>{{ problem }}</p></div>
    }
    @if (!auth.isLoggedIn()) {
      <p data-testid="saved-login">
        <a routerLink="/login" [queryParams]="{ returnUrl: '/saved' }">Log in</a> to see what you saved.
      </p>
    } @else if (errorText(); as message) {
      <div class="alert" role="alert"><p>{{ message }}</p></div>
      <button class="btn btn--quiet" type="button" (click)="saved.reload()">Try again</button>
    } @else if (saved.hasValue()) {
      @let s = saved.value();
      @if (s.items.length === 0) {
        <div class="empty" data-testid="saved-empty">
          @if (pageNumber() === 0) {
            <p><strong>Nothing saved yet.</strong></p>
            <p class="muted">Use the menu on a post to save it; it will be here when you come back.</p>
          } @else {
            <p><strong>No saved items on this page.</strong></p>
            <p><a routerLink="/saved">Back to the first page</a></p>
          }
        </div>
      } @else {
        <ol class="feed" aria-label="Saved items, newest first" data-testid="saved-list">
          @for (item of s.items; track item.type + item.id) {
            <li class="post-card">
              <div class="post-card__score"><span class="visually-hidden">Score: </span>{{ item.score }}</div>
              <div class="post-card__main">
                <p class="post-card__kind">{{ item.type === 'POST' ? 'Post' : 'Comment on' }}</p>
                <h2 class="post-card__title"><a [routerLink]="['/posts', item.postId]">{{ item.title }}</a></h2>
                @if (item.preview) {
                  <p class="post-card__preview">{{ item.preview }}</p>
                }
                <p class="post-card__meta">
                  <a [routerLink]="['/c', item.communitySlug]">c/{{ item.communitySlug }}</a>
                  @if (item.authorName) {
                    · u/{{ item.authorName }}
                  }
                  · saved <app-time-ago [iso]="item.savedAt" /> ·
                  <button class="link-button" type="button" [disabled]="busyKey() === item.type + item.id" (click)="unsave(item.type, item.id)"
                    [attr.aria-label]="'Remove ' + item.title + ' from saved'">Unsave</button>
                </p>
              </div>
            </li>
          }
        </ol>
        @if (pageNumber() > 0 || s.hasNext) {
          <nav class="pager" aria-label="Saved pages">
            @if (pageNumber() > 0) {
              <a class="btn btn--quiet" routerLink="/saved" [queryParams]="pageParams(pageNumber() - 1)">Previous</a>
            } @else {
              <span class="pager__spacer"></span>
            }
            <span class="muted">Page {{ pageNumber() + 1 }}</span>
            @if (s.hasNext) {
              <a class="btn btn--quiet" routerLink="/saved" [queryParams]="pageParams(pageNumber() + 1)">Next</a>
            } @else {
              <span class="pager__spacer"></span>
            }
          </nav>
        }
      }
    } @else {
      <ol class="feed feed--loading" aria-hidden="true" data-testid="saved-loading">
        @for (n of skeleton; track n) {
          <li class="post-card"><div class="skeleton skeleton--score"></div><div><div class="skeleton skeleton--title"></div><div class="skeleton skeleton--text"></div></div></li>
        }
      </ol>
      <p class="visually-hidden" role="status">Loading your saved items…</p>
    }
  `,
})
export class SavedPage {
  private readonly api = inject(LibraryApi);
  protected readonly auth = inject(AuthService);

  readonly page = input<string | undefined>(undefined);

  protected readonly skeleton = [1, 2, 3];
  protected readonly pageNumber = computed(() => {
    const n = Number.parseInt(this.page() ?? '0', 10);
    return Number.isInteger(n) && n > 0 ? n : 0;
  });

  /** A logged-out visitor makes no request: the params are undefined, so the resource stays idle. */
  protected readonly saved = rxResource({
    params: () => (this.auth.isLoggedIn() ? { page: this.pageNumber() } : undefined),
    stream: ({ params }) => this.api.saved(params.page, PAGE_SIZE),
  });

  protected readonly errorText = computed(() => {
    const e = this.saved.error();
    return e === undefined ? null : describeError(e).summary;
  });

  protected readonly busyKey = signal<string | null>(null);
  protected readonly actionError = signal<string | null>(null);

  protected pageParams(page: number): { page: number | null } {
    return { page: page > 0 ? page : null };
  }

  protected unsave(type: 'POST' | 'COMMENT', id: number): void {
    this.busyKey.set(type + id);
    this.actionError.set(null);
    (type === 'POST' ? this.api.unsavePost(id) : this.api.unsaveComment(id)).subscribe({
      next: () => {
        this.busyKey.set(null);
        this.saved.reload();
      },
      error: (e: unknown) => {
        this.busyKey.set(null);
        this.actionError.set(describeError(e).summary);
      },
    });
  }
}
