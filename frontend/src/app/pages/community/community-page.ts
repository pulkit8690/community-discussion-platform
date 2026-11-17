import { HttpErrorResponse } from '@angular/common/http';
import { Component, computed, effect, inject, input, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { finalize } from 'rxjs';
import { CommunitiesApi } from '../../api/communities-api';
import { FeedApi } from '../../api/feed-api';
import { ThreadApi } from '../../api/thread-api';
import { ConfirmDialog } from '../../components/confirm-dialog';
import { ItemMenu } from '../../components/item-menu';
import { PostComposer } from '../../components/post-composer';
import { TimeAgo } from '../../components/time-ago';
import { AuthService } from '../../core/auth.service';
import { describeError } from '../../core/problem';

/** The feed is always requested at this size: it is the shape the server caches. */
export const FEED_SIZE = 20;

/**
 * A community: its header (name, description, owner), the post composer and the hot feed. The page number lives in
 * the URL (?page=N), so back, forward and sharing all work.
 */
@Component({
  selector: 'app-community-page',
  imports: [RouterLink, PostComposer, TimeAgo, ItemMenu, ConfirmDialog],
  templateUrl: './community-page.html',
  styleUrl: './community-page.css',
})
export class CommunityPage {
  private readonly api = inject(FeedApi);
  private readonly communitiesApi = inject(CommunitiesApi);
  private readonly threadApi = inject(ThreadApi);
  private readonly router = inject(Router);
  protected readonly auth = inject(AuthService);

  /** Bound from the :slug route parameter. */
  readonly slug = input.required<string>();
  /** Bound from the ?page= query parameter (a string, or absent). */
  readonly page = input<string | undefined>(undefined);

  protected readonly pageNumber = computed(() => {
    const n = Number.parseInt(this.page() ?? '0', 10);
    return Number.isInteger(n) && n > 0 ? n : 0;
  });

  protected readonly community = rxResource({
    params: () => ({ slug: this.slug() }),
    stream: ({ params }) => this.communitiesApi.get(params.slug),
  });

  protected readonly feed = rxResource({
    params: () => ({ slug: this.slug(), page: this.pageNumber() }),
    stream: ({ params }) => this.api.feed(params.slug, params.page, FEED_SIZE),
  });

  protected readonly errorView = computed(() => {
    const error = this.feed.error();
    return error === undefined ? null : describeError(error);
  });

  /** Only the owner sees the delete button; a seeded community has no owner, so nobody does. */
  protected readonly isOwner = computed(() => {
    const me = this.auth.user();
    const c = this.community.hasValue() ? this.community.value() : null;
    return me !== null && c !== null && c.ownerId !== null && c.ownerId === me.id;
  });

  /** What the open confirmation is for: a post (by id) or this whole community. */
  protected readonly deleting = signal<{ kind: 'post'; id: number } | { kind: 'community' } | null>(null);
  protected readonly deleteBusy = signal(false);
  protected readonly deleteError = signal<string | null>(null);

  constructor() {
    // an unknown or deleted community shows the not-found page and keeps the address
    effect(() => {
      const error = this.feed.error() ?? this.community.error();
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

  protected isMine(authorId: number): boolean {
    const me = this.auth.user();
    return me !== null && me.id === authorId;
  }

  protected askDeletePost(id: number): void {
    this.deleteError.set(null);
    this.deleting.set({ kind: 'post', id });
  }

  protected askDeleteCommunity(): void {
    this.deleteError.set(null);
    this.deleting.set({ kind: 'community' });
  }

  protected cancelDelete(): void {
    this.deleting.set(null);
    this.deleteError.set(null);
  }

  protected confirmDelete(): void {
    const target = this.deleting();
    if (target === null || this.deleteBusy()) {
      return;
    }
    this.deleteBusy.set(true);
    this.deleteError.set(null);
    const request = target.kind === 'post' ? this.threadApi.deletePost(target.id) : this.communitiesApi.delete(this.slug());
    request.pipe(finalize(() => this.deleteBusy.set(false))).subscribe({
      next: () => {
        this.deleting.set(null);
        if (target.kind === 'post') {
          this.feed.reload();
        } else {
          void this.router.navigateByUrl('/');
        }
      },
      error: (err: unknown) => this.deleteError.set(describeError(err).summary),
    });
  }
}
