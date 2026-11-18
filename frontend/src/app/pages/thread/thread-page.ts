import { HttpErrorResponse } from '@angular/common/http';
import { NgTemplateOutlet } from '@angular/common';
import { Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { Observable, finalize } from 'rxjs';
import { CommunitiesApi } from '../../api/communities-api';
import { CommentSortName, ThreadApi } from '../../api/thread-api';
import { VoteApi } from '../../api/vote-api';
import { CommentForm } from '../../components/comment-form';
import { ConfirmDialog } from '../../components/confirm-dialog';
import { ReportDialog } from '../../components/report-dialog';
import { ItemMenu } from '../../components/item-menu';
import { TimeAgo } from '../../components/time-ago';
import { VoteButtons } from '../../components/vote-buttons';
import { AuthService } from '../../core/auth.service';
import { MyCommunities } from '../../core/my-communities';
import { PostStates } from '../../core/post-states';
import { ToastService } from '../../core/toast';
import { LibraryApi } from '../../api/library-api';
import { describeError } from '../../core/problem';
import { planVote } from '../../core/vote';
import { VoteTarget, findVote, setVote, voteKey } from './thread-state';

/** One post with its comments and replies: reading, voting, commenting. */
@Component({
  selector: 'app-thread-page',
  imports: [RouterLink, VoteButtons, TimeAgo, CommentForm, ItemMenu, ConfirmDialog, ReportDialog, NgTemplateOutlet],
  templateUrl: './thread-page.html',
  styleUrl: './thread-page.css',
})
export class ThreadPage {
  private readonly threadApi = inject(ThreadApi);
  private readonly voteApi = inject(VoteApi);
  private readonly communitiesApi = inject(CommunitiesApi);
  private readonly router = inject(Router);
  private readonly library = inject(LibraryApi);
  private readonly toast = inject(ToastService);
  private readonly communities = inject(MyCommunities);
  protected readonly states = inject(PostStates);
  protected readonly auth = inject(AuthService);

  /** Bound from the :id route parameter. */
  readonly id = input.required<string>();
  /** Bound from ?commentSort= (best, top or new; anything else means best). */
  readonly commentSort = input<string | undefined>(undefined);

  protected readonly sortChoices: { value: CommentSortName; label: string }[] = [
    { value: 'best', label: 'Best' },
    { value: 'top', label: 'Top' },
    { value: 'new', label: 'New' },
  ];
  protected readonly currentSort = computed<CommentSortName>(() => this.sortChoices.find((c) => c.value === this.commentSort())?.value ?? 'best');

  protected readonly postId = computed(() => Number.parseInt(this.id(), 10));

  /**
   * The thread. The interceptor attaches the token when there is one, so `myVote` comes back for a logged-in
   * reader. `reload()` keeps the old value on screen while the new one loads, which is what keeps the scroll
   * position steady after a comment is added.
   */
  protected readonly thread = rxResource({
    params: () => ({ id: this.postId(), sort: this.currentSort() }),
    stream: ({ params }) => this.threadApi.getThread(params.id, params.sort),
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

  /** Top-level comments that are folded: only their header and the number of hidden replies show. */
  protected readonly collapsed = signal<ReadonlySet<number>>(new Set());

  /** The one body being edited (post or comment), with its text. */
  protected readonly editing = signal<{ kind: 'post' | 'comment'; id: number } | null>(null);
  protected readonly editText = signal('');
  protected readonly editBusy = signal(false);
  protected readonly editError = signal<string | null>(null);

  protected readonly reporting = signal<{ kind: 'POST' | 'COMMENT'; id: number } | null>(null);
  protected readonly removing = signal<{ kind: 'post' | 'comment'; id: number } | null>(null);
  protected readonly removeBusy = signal(false);
  protected readonly removeError = signal<string | null>(null);

  /** Comments saved in this visit. The server has no per-comment state call, so after a reload the button reads Save again (saving twice is harmless). */
  protected readonly savedComments = signal<ReadonlySet<number>>(new Set());

  protected readonly leader = computed(() => {
    const t = this.thread.hasValue() ? this.thread.value() : undefined;
    return t !== undefined && this.communities.isLeader(t.post.communityId);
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
    // the Save button of the post needs to know whether it is already saved
    effect(() => {
      const id = this.postId();
      if (!Number.isNaN(id) && this.auth.isLoggedIn()) {
        untracked(() => this.states.load([id]));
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

  /** What the "..." menu offers for one item. `any` false means no menu at all (deleted and removed items have none). */
  protected menuFlags(authorId: number | null, deleted: boolean, removed: boolean | undefined) {
    const gone = deleted || removed === true;
    const mine = this.isMine(authorId);
    const edit = mine && !gone;
    const del = mine && !gone;
    const report = this.auth.isLoggedIn() && !mine && !gone;
    const remove = this.leader() && !gone;
    return { edit, del, report, remove, any: edit || del || report || remove };
  }

  protected chooseSort(value: string): void {
    void this.router.navigate([], { queryParams: { commentSort: value === 'best' ? null : value } });
  }

  protected toggleCollapse(id: number): void {
    this.collapsed.update((set) => {
      const next = new Set(set);
      if (next.has(id)) {
        next.delete(id);
      } else {
        next.add(id);
      }
      return next;
    });
  }

  protected startEdit(kind: 'post' | 'comment', id: number, body: string | null): void {
    this.editing.set({ kind, id });
    this.editText.set(body ?? '');
    this.editError.set(null);
  }

  protected cancelEdit(): void {
    this.editing.set(null);
    this.editError.set(null);
  }

  protected isEditing(kind: 'post' | 'comment', id: number): boolean {
    const e = this.editing();
    return e !== null && e.kind === kind && e.id === id;
  }

  protected saveEdit(): void {
    const target = this.editing();
    const body = this.editText().trim();
    if (target === null || this.editBusy()) {
      return;
    }
    if (body.length === 0 || body.length > 10_000) {
      this.editError.set('The text must be 1 to 10,000 characters.');
      return;
    }
    this.editBusy.set(true);
    this.editError.set(null);
    const request: Observable<unknown> = target.kind === 'post' ? this.threadApi.editPost(target.id, body) : this.threadApi.editComment(target.id, body);
    request.pipe(finalize(() => this.editBusy.set(false))).subscribe({
      next: () => {
        this.editing.set(null);
        this.toast.success('Saved your edit.');
        this.thread.reload();
      },
      error: (e: unknown) => this.editError.set(describeError(e).summary),
    });
  }

  protected toggleSaveComment(id: number): void {
    const wasSaved = this.savedComments().has(id);
    this.flipSavedComment(id, !wasSaved);
    (wasSaved ? this.library.unsaveComment(id) : this.library.saveComment(id)).subscribe({
      next: () => this.toast.success(wasSaved ? 'Removed from saved.' : 'Comment saved.'),
      error: (e: unknown) => {
        this.flipSavedComment(id, wasSaved);
        this.toast.error(`Could not ${wasSaved ? 'unsave' : 'save'} the comment. ${describeError(e).summary}`);
      },
    });
  }

  private flipSavedComment(id: number, saved: boolean): void {
    this.savedComments.update((set) => {
      const next = new Set(set);
      if (saved) {
        next.add(id);
      } else {
        next.delete(id);
      }
      return next;
    });
  }

  protected askRemove(kind: 'post' | 'comment', id: number): void {
    this.removeError.set(null);
    this.removing.set({ kind, id });
  }

  protected confirmRemove(): void {
    const target = this.removing();
    if (target === null || this.removeBusy()) {
      return;
    }
    this.removeBusy.set(true);
    this.removeError.set(null);
    const request = target.kind === 'post' ? this.threadApi.removePost(target.id) : this.threadApi.removeComment(target.id);
    request.pipe(finalize(() => this.removeBusy.set(false))).subscribe({
      next: () => {
        this.removing.set(null);
        this.toast.success(target.kind === 'post' ? 'Post removed.' : 'Comment removed.');
        this.thread.reload();
      },
      error: (e: unknown) => this.removeError.set(describeError(e).summary),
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
          this.toast.success('Post deleted.');
          this.goToCommunityFeed();
        } else {
          this.toast.success('Comment deleted.');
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
