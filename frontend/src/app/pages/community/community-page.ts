import { HttpErrorResponse } from '@angular/common/http';
import { Component, computed, effect, inject, input, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { finalize } from 'rxjs';
import { CommunitiesApi } from '../../api/communities-api';
import { FeedApi } from '../../api/feed-api';
import { ThreadApi } from '../../api/thread-api';
import { CommunityCard } from '../../components/community-card';
import { ConfirmDialog } from '../../components/confirm-dialog';
import { MembershipButton } from '../../components/membership-button';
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
  imports: [RouterLink, PostComposer, TimeAgo, ItemMenu, ConfirmDialog, CommunityCard, MembershipButton],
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

  /**
   * A private community answers its feed with 403 for anyone who is not an active member (the body carries the public info).
   * That is the locked page: not an error to retry, but a state with a way forward (request to join, or wait).
   */
  protected readonly locked = computed(() => {
    const error = this.feed.error();
    return error instanceof HttpErrorResponse && error.status === 403;
  });

  protected readonly errorView = computed(() => {
    const error = this.feed.error();
    return error === undefined || this.locked() ? null : describeError(error);
  });

  protected readonly pending = computed(() => {
    const c = this.community.hasValue() ? this.community.value() : null;
    return c?.myMembership?.status === 'PENDING';
  });

  /** What the open confirmation is for: a post (by id). */
  protected readonly deleting = signal<{ kind: 'post'; id: number } | null>(null);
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

  /** After a join, a leave or a cancelled request: both the card and the feed depend on the membership. */
  protected membershipChanged(): void {
    this.community.reload();
    this.feed.reload();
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
    this.threadApi.deletePost(target.id).pipe(finalize(() => this.deleteBusy.set(false))).subscribe({
      next: () => {
        this.deleting.set(null);
        this.feed.reload();
      },
      error: (err: unknown) => this.deleteError.set(describeError(err).summary),
    });
  }
}
