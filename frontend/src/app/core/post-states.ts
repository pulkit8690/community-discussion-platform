import { Injectable, inject, signal } from '@angular/core';
import { PostState } from '../api/api-types';
import { LibraryApi } from '../api/library-api';
import { AuthService } from './auth.service';
import { describeError } from './problem';
import { ToastService } from './toast';

/**
 * What the signed-in person has done to posts they can see in a list: saved, hidden, own vote. A list page calls
 * {@link load} with the ids it just showed (50 at a time, the server limit) and the cards read {@link isSaved}. Saving is
 * optimistic: the flag flips at once, and is put back with an error toast if the server refuses.
 *
 * A {@link load} answer that was requested BEFORE the person changed a post and arrives AFTER it is older than what they did, so it
 * must not overwrite that post: without this, clicking Save while the page's own post-states request was still in flight made the
 * button flip back to "Save" (the server had saved it; the stale answer said "not saved"). Each local change gets a sequence
 * number, each request remembers the sequence it was sent at, and a post changed since then is skipped for that answer only.
 */
@Injectable({ providedIn: 'root' })
export class PostStates {
  private readonly api = inject(LibraryApi);
  private readonly auth = inject(AuthService);
  private readonly toast = inject(ToastService);

  readonly states = signal<Record<number, PostState>>({});

  /** Bumped on every local change; the value a request was sent at is compared with {@link changedAt}. */
  private sequence = 0;
  /** postId -> the sequence number of the last local change to that post. */
  private readonly changedAt = new Map<number, number>();

  /** Merge the states of these posts. A logged-out visitor makes no request. */
  load(ids: number[]): void {
    if (!this.auth.isLoggedIn() || ids.length === 0) {
      return;
    }
    for (let i = 0; i < ids.length; i += 50) {
      const sentAt = this.sequence; // anything the person changes after this moment is newer than the answer
      this.api.postStates(ids.slice(i, i + 50)).subscribe({
        next: (result) =>
          this.states.update((current) => {
            const merged = { ...current };
            for (const [id, state] of Object.entries(result)) {
              if ((this.changedAt.get(Number(id)) ?? 0) > sentAt) {
                continue; // changed locally since this was requested: this answer is stale for that post
              }
              merged[Number(id)] = state;
            }
            return merged;
          }),
        error: () => undefined, // the Save labels simply stay "Save": a missing convenience, not an error worth a toast
      });
    }
  }

  /** null when unknown (not loaded, or a visitor). */
  isSaved(postId: number): boolean | null {
    const state = this.states()[postId];
    return state === undefined ? (this.auth.isLoggedIn() ? false : null) : state.saved;
  }

  isHidden(postId: number): boolean {
    return this.states()[postId]?.hidden ?? false;
  }

  /** Save or unsave a post, with a toast either way. */
  toggleSave(postId: number): void {
    const wasSaved = this.isSaved(postId) === true;
    this.set(postId, !wasSaved);
    (wasSaved ? this.api.unsavePost(postId) : this.api.savePost(postId)).subscribe({
      next: () => this.toast.success(wasSaved ? 'Removed from saved.' : 'Saved. Find it under Saved in your menu.'),
      error: (e: unknown) => {
        this.set(postId, wasSaved);
        this.toast.error(`Could not ${wasSaved ? 'unsave' : 'save'} the post. ${describeError(e).summary}`);
      },
    });
  }

  private set(postId: number, saved: boolean): void {
    this.changedAt.set(postId, ++this.sequence);
    this.states.update((current) => ({ ...current, [postId]: { myVote: current[postId]?.myVote ?? 0, hidden: current[postId]?.hidden ?? false, saved } }));
  }
}
