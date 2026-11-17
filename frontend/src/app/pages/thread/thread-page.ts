import { HttpErrorResponse } from '@angular/common/http';
import { Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { finalize } from 'rxjs';
import { CommunitiesApi } from '../../api/communities-api';
import { ThreadApi } from '../../api/thread-api';
import { VoteApi } from '../../api/vote-api';
import { CommentForm } from '../../components/comment-form';
import { ConfirmDialog } from '../../components/confirm-dialog';
import { ItemMenu } from '../../components/item-menu';
import { TimeAgo } from '../../components/time-ago';
import { VoteButtons } from '../../components/vote-buttons';
import { AuthService } from '../../core/auth.service';
import { describeError } from '../../core/problem';
import { planVote } from '../../core/vote';
import { VoteTarget, findVote, setVote, voteKey } from './thread-state';

/** One post with its comments and replies: reading, voting, commenting. */
@Component({
  selector: 'app-thread-page',
  imports: [RouterLink, VoteButtons, TimeAgo, CommentForm, ItemMenu, ConfirmDialog],
  templateUrl: './thread-page.html',
  styleUrl: './thread-page.css',
})
export class ThreadPage {
  private readonly threadApi = inject(ThreadApi);
  private readonly voteApi = inject(VoteApi);
  private readonly communitiesApi = inject(CommunitiesApi);
  private readonly router = inject(Router);
  protected readonly auth = inject(AuthService);

  /** Bound from the :id route parameter. */
  readonly id = input.required<string>();

  protected readonly postId = computed(() => Number.parseInt(this.id(), 10));

  /**
   * The thread. The interceptor attaches the token when there is one, so `myVote` comes back for a logged-in
   * reader. `reload()` keeps the old value on screen while the new one loads, which is what keeps the scroll
   * position steady after a comment is added.
   */
  protected readonly thread = rxResource({
    params: () => ({ id: this.postId() }),
    stream: ({ params }) => this.threadApi.getThread(params.id),
  });

  protected readonly errorView = computed(() => {
    const error = this.thread.error();
    return error === undefined ? null : describeError(error);
  });

  /** Which top-level comment has its reply form open (one at a time). */
  protected readonly replyingTo = signal<number | null>(null);
  /** Targets with a vote request in flight; their buttons are disabled. */
  protected readonly pending = signal<ReadonlySet<string>>(new Set());
  protected readonly voteError = signal<string | null>(null);

  /** The post or comment the delete confirmation is open for, if any. */
  protected readonly deleting = signal<{ kind: 'post' | 'comment'; id: number } | null>(null);
  protected readonly deleteBusy = signal(false);
  protected readonly deleteError = signal<string | null>(null);

  protected readonly commentCount = computed(() => {
    const t = this.thread.hasValue() ? this.thread.value() : undefined;
    return t ? t.comments.reduce((sum, c) => sum + 1 + c.replies.length, 0) : 0;
  });

  private lastLoggedIn = this.auth.isLoggedIn();

  constructor() {
    // an unknown (or malformed) post id shows the not-found page and keeps the address
    effect(() => {
      const error = this.thread.error();
      if ((error instanceof HttpErrorResponse && error.status === 404) || Number.isNaN(this.postId())) {
        void this.router.navigateByUrl('/not-found', { skipLocationChange: true });
      }
    });
    // logging in or out while on the page: re-fetch so myVote matches who is looking
    effect(() => {
      const loggedIn = this.auth.isLoggedIn();
      untracked(() => {
        if (loggedIn !== this.lastLoggedIn) {
          this.lastLoggedIn = loggedIn;
          this.thread.reload();
        }
      });
    });
  }

  /** Only the author gets the menu; the server checks again (403). A deleted item has no author id, so never matches. */
  protected isMine(authorId: number | null): boolean {
    const me = this.auth.user();
    return me !== null && authorId !== null && me.id === authorId;
  }

  protected askDelete(kind: 'post' | 'comment', id: number): void {
    this.deleteError.set(null);
    this.deleting.set({ kind, id });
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
    const request = target.kind === 'post' ? this.threadApi.deletePost(target.id) : this.threadApi.deleteComment(target.id);
    request.pipe(finalize(() => this.deleteBusy.set(false))).subscribe({
      next: () => {
        this.deleting.set(null);
        if (target.kind === 'post') {
          this.goToCommunityFeed();
        } else {
          this.thread.reload(); // keeps the old thread on screen while it loads, so the scroll position stays
        }
      },
      error: (err: unknown) => this.deleteError.set(describeError(err).summary),
    });
  }

  /** The thread only knows the community id, so the slug comes from the list; if that fails, home is a safe place. */
  private goToCommunityFeed(): void {
    const communityId = this.thread.hasValue() ? this.thread.value().post.communityId : null;
    this.communitiesApi.list().subscribe({
      next: (list) => {
        const community = list.find((c) => c.id === communityId);
        void this.router.navigate(community ? ['/c', community.slug] : ['/']);
      },
      error: () => void this.router.navigate(['/']),
    });
  }

  protected isPending(target: VoteTarget): boolean {
    return this.pending().has(voteKey(target));
  }

  protected vote(target: VoteTarget, clicked: 1 | -1): void {
    if (!this.auth.isLoggedIn()) {
      void this.router.navigate(['/login'], { queryParams: { returnUrl: `/posts/${this.id()}` } });
      return;
    }
    const key = voteKey(target);
    const thread = this.thread.hasValue() ? this.thread.value() : undefined;
    const before = thread ? findVote(thread, target) : null;
    if (before === null || this.pending().has(key)) {
      return;
    }

    // 1. optimistic: the score and highlight change at once
    const plan = planVote(before.myVote, clicked);
    this.voteError.set(null);
    this.thread.update((t) => (t ? setVote(t, target, before.score + plan.scoreDelta, plan.value) : t));
    this.setPending(key, true);

    const request =
      target.kind === 'post' ? this.voteApi.votePost(target.id, plan.value) : this.voteApi.voteComment(target.id, plan.value);
    request.pipe(finalize(() => this.setPending(key, false))).subscribe({
      // 2. reconcile with what the server says is true now (other people may have voted too)
      next: (response) => this.thread.update((t) => (t ? setVote(t, target, response.score, response.myVote) : t)),
      // 3. or put back exactly what was there before and say so
      error: (err: unknown) => {
        this.thread.update((t) => (t ? setVote(t, target, before.score, before.myVote) : t));
        this.voteError.set(`Your vote was not saved. ${describeError(err).summary}`);
      },
    });
  }

  protected startReply(commentId: number): void {
    if (!this.auth.isLoggedIn()) {
      void this.router.navigate(['/login'], { queryParams: { returnUrl: `/posts/${this.id()}` } });
      return;
    }
    this.replyingTo.set(commentId);
  }

  /** After a comment or reply is posted: close the reply form and re-fetch (the server decides the order). */
  protected onPosted(): void {
    this.replyingTo.set(null);
    this.thread.reload();
  }

  private setPending(key: string, on: boolean): void {
    this.pending.update((current) => {
      const next = new Set(current);
      if (on) {
        next.add(key);
      } else {
        next.delete(key);
      }
      return next;
    });
  }
}
