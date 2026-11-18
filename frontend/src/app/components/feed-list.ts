import { Component, ElementRef, afterNextRender, computed, effect, inject, input, signal, untracked, viewChild } from '@angular/core';
import { Observable } from 'rxjs';
import { finalize } from 'rxjs';
import { FeedItem } from '../api/api-types';
import { ThreadApi } from '../api/thread-api';
import { PostStates } from '../core/post-states';
import { describeError } from '../core/problem';
import { ToastService } from '../core/toast';
import { ConfirmDialog } from './confirm-dialog';
import { PostCard } from './post-card';
import { ReportDialog } from './report-dialog';

export const FEED_PAGE_SIZE = 20;

/** What a page hands to the list: one page of items and whether another one exists. */
export interface FeedPageResult {
  items: FeedItem[];
  hasNext: boolean;
}

/** Appends a page to what is already shown, skipping ids that are already there (offset paging can repeat a row when ranks change). */
export function appendUnique(current: FeedItem[], incoming: FeedItem[]): FeedItem[] {
  const seen = new Set(current.map((i) => i.id));
  return [...current, ...incoming.filter((i) => !seen.has(i.id))];
}

/**
 * A feed with infinite scroll. The page gives it a `source(page)` and a `resetKey`; when the key changes (another sort, another
 * community) the list starts again from page 0. The next page is requested when the sentinel below the last card scrolls
 * into view (IntersectionObserver), never twice at once, and its items are de-duplicated by id. States: loading skeleton,
 * the empty slot (projected by the page), an error with Retry, "end of feed" when there is no next page. Each card has Save,
 * and a menu with Report, Delete (author) and Remove (moderator), with the dialogs and toasts handled here.
 */
@Component({
  selector: 'app-feed-list',
  imports: [PostCard, ConfirmDialog, ReportDialog],
  styleUrl: './feed-list.css',
  template: `
    @if (items().length > 0) {
      <ol class="feed" [attr.aria-label]="ariaLabel()" data-testid="popular-feed">
        @for (item of visible(); track item.id) {
          <app-post-card
            [item]="item"
            [showCommunity]="showCommunity()"
            (saveToggled)="states.toggleSave(item.id)"
            (deleteRequested)="dialog.set({ kind: 'delete', item })"
            (reportRequested)="dialog.set({ kind: 'report', item })"
            (removeRequested)="dialog.set({ kind: 'remove', item })"
          />
        }
      </ol>
    }

    @if (error(); as message) {
      <div class="alert" role="alert"><p>{{ message }}</p></div>
      <button class="btn btn--quiet" type="button" (click)="loadNext()">Try again</button>
    } @else if (loading() && items().length === 0) {
      <ol class="feed feed--loading" aria-hidden="true" data-testid="feed-loading">
        @for (n of skeleton; track n) {
          <li class="skeleton-card"><div class="skeleton skeleton--score"></div><div class="skeleton-lines"><div class="skeleton skeleton--title"></div><div class="skeleton skeleton--text"></div></div></li>
        }
      </ol>
      <p class="visually-hidden" role="status">Loading the feed…</p>
    } @else if (loaded() && items().length === 0) {
      <div class="empty" data-testid="empty-feed"><ng-content /></div>
    } @else if (loading()) {
      <p class="muted feed-status" role="status" data-testid="loading-more">Loading more…</p>
    } @else if (!hasNext() && items().length > 0) {
      <p class="muted feed-status" data-testid="end-of-feed">You have reached the end.</p>
    }
    <div #sentinel class="sentinel" aria-hidden="true"></div>

    @if (dialog(); as d) {
      @switch (d.kind) {
        @case ('delete') {
          <app-confirm-dialog heading="Delete this post?" message="The title stays, but the text and your name are removed. Comments stay readable. This cannot be undone."
            [busy]="busy()" [error]="dialogError()" (confirmed)="confirm(d.item)" (cancelled)="closeDialog()" />
        }
        @case ('remove') {
          <app-confirm-dialog heading="Remove this post as a moderator?" message="The post leaves the feed and shows as [removed]. The author is not told why. Comments stay readable."
            confirmLabel="Remove post" busyLabel="Removing…" [busy]="busy()" [error]="dialogError()" (confirmed)="confirm(d.item)" (cancelled)="closeDialog()" />
        }
        @case ('report') {
          <app-report-dialog kind="POST" [targetId]="d.item.id" (closed)="closeDialog()" />
        }
      }
    }
  `,
})
export class FeedList {
  private readonly threadApi = inject(ThreadApi);
  private readonly toast = inject(ToastService);
  protected readonly states = inject(PostStates);

  /** Requests one page (0-based). The list never asks for a page it has, or while one is in flight. */
  readonly source = input.required<(page: number) => Observable<FeedPageResult>>();
  /** Changes whenever the list must start again (sort, time filter, community, who is signed in). */
  readonly resetKey = input.required<string>();
  readonly showCommunity = input(false);
  readonly ariaLabel = input('Posts');

  protected readonly skeleton = [1, 2, 3, 4];
  protected readonly items = signal<FeedItem[]>([]);
  protected readonly loading = signal(false);
  protected readonly loaded = signal(false);
  protected readonly hasNext = signal(true);
  protected readonly error = signal<string | null>(null);
  protected readonly dialog = signal<{ kind: 'delete' | 'remove' | 'report'; item: FeedItem } | null>(null);
  protected readonly busy = signal(false);
  protected readonly dialogError = signal<string | null>(null);
  /** Posts the person hid (none can be hidden from this UI yet, but the server state is respected). */
  protected readonly visible = computed(() => this.items().filter((i) => !this.states.isHidden(i.id)));

  private page = 0;
  /** Bumped on every reset; a response for an older generation is thrown away. */
  private generation = 0;
  private observer: IntersectionObserver | null = null;
  private readonly sentinel = viewChild<ElementRef<HTMLElement>>('sentinel');

  constructor() {
    effect(() => {
      this.resetKey();
      untracked(() => this.reset());
    });
    afterNextRender(() => {
      const el = this.sentinel()?.nativeElement;
      if (el && typeof IntersectionObserver !== 'undefined') {
        this.observer = new IntersectionObserver((entries) => entries.some((e) => e.isIntersecting) && this.loadNext(), { rootMargin: '300px' });
        this.observer.observe(el);
      }
    });
  }

  private reset(): void {
    this.generation++;
    this.page = 0;
    this.items.set([]);
    this.hasNext.set(true);
    this.loaded.set(false);
    this.error.set(null);
    this.loading.set(false);
    this.loadNext();
  }

  protected loadNext(): void {
    if (this.loading() || !this.hasNext()) {
      return;
    }
    const generation = this.generation;
    this.loading.set(true);
    this.error.set(null);
    this.source()(this.page).subscribe({
      next: (result) => {
        if (generation !== this.generation) {
          return;
        }
        const before = this.items();
        const merged = appendUnique(before, result.items);
        this.items.set(merged);
        this.states.load(merged.slice(before.length).map((i) => i.id));
        this.page++;
        this.hasNext.set(result.hasNext);
        this.loaded.set(true);
        this.loading.set(false);
        this.rewatch();
      },
      error: (e: unknown) => {
        if (generation !== this.generation) {
          return;
        }
        this.error.set(describeError(e).summary);
        this.loading.set(false);
      },
    });
  }

  /** After a page arrives the sentinel may still be on screen (a short page): observing again fires a fresh check. */
  private rewatch(): void {
    const el = this.sentinel()?.nativeElement;
    if (this.observer && el) {
      this.observer.unobserve(el);
      this.observer.observe(el);
    }
  }

  protected closeDialog(): void {
    this.dialog.set(null);
    this.dialogError.set(null);
  }

  protected confirm(item: FeedItem): void {
    const d = this.dialog();
    if (d === null || this.busy()) {
      return;
    }
    this.busy.set(true);
    this.dialogError.set(null);
    const request = d.kind === 'remove' ? this.threadApi.removePost(item.id) : this.threadApi.deletePost(item.id);
    request.pipe(finalize(() => this.busy.set(false))).subscribe({
      next: () => {
        this.items.update((list) => list.filter((i) => i.id !== item.id));
        this.toast.success(d.kind === 'remove' ? 'Post removed.' : 'Post deleted.');
        this.closeDialog();
      },
      error: (e: unknown) => this.dialogError.set(describeError(e).summary),
    });
  }
}
