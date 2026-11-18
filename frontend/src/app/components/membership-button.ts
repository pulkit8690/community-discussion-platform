import { Component, computed, inject, input, output, signal } from '@angular/core';
import { Router } from '@angular/router';
import { Observable, finalize } from 'rxjs';
import { CommunityResponse } from '../api/api-types';
import { MembershipApi } from '../api/membership-api';
import { AuthService } from '../core/auth.service';
import { MyCommunities } from '../core/my-communities';
import { describeError } from '../core/problem';

export type MembershipState = 'anonymous' | 'owner' | 'member' | 'pending' | 'none';

/** What the button should offer, from the caller's own membership row. Exported so it can be tested on its own. */
export function membershipState(community: CommunityResponse, loggedIn: boolean): MembershipState {
  if (!loggedIn) {
    return 'anonymous';
  }
  const mine = community.myMembership;
  if (mine === null) {
    return 'none';
  }
  if (mine.status === 'PENDING') {
    return 'pending';
  }
  return mine.role === 'OWNER' ? 'owner' : 'member';
}

/**
 * Join / Joined / Request to join / Pending, depending on the community's visibility and the caller's membership row.
 * A public community is joined at once; a private one records a request that a leader has to approve. Clicking "Joined"
 * leaves, clicking "Pending" cancels the request. The owner cannot leave (the server answers 409).
 */
@Component({
  selector: 'app-membership-button',
  template: `
    @switch (state()) {
      @case ('anonymous') {
        <button class="btn" type="button" (click)="signIn()" data-testid="membership-button">
          {{ community().visibility === 'PRIVATE' ? 'Log in to request to join' : 'Log in to join' }}
        </button>
      }
      @case ('owner') {
        <span class="role-note" data-testid="membership-button">You own this community</span>
      }
      @case ('member') {
        <button class="btn btn--quiet" type="button" [disabled]="busy()" (click)="leave()" data-testid="membership-button" [attr.aria-label]="'Joined. Click to leave ' + community().name">
          {{ busy() ? 'Leaving…' : 'Joined ✓' }}
        </button>
      }
      @case ('pending') {
        <button class="btn btn--quiet" type="button" [disabled]="busy()" (click)="leave()" data-testid="membership-button" aria-label="Request pending. Click to cancel the request">
          {{ busy() ? 'Cancelling…' : 'Pending (cancel)' }}
        </button>
      }
      @default {
        <button class="btn" type="button" [disabled]="busy()" (click)="join()" data-testid="membership-button">
          {{ busy() ? 'Sending…' : community().visibility === 'PRIVATE' ? 'Request to join' : 'Join' }}
        </button>
      }
    }
    @if (error(); as message) {
      <p class="field__error" role="alert">{{ message }}</p>
    }
  `,
  styles: `
    :host { display: block; }
    .btn { width: 100%; max-width: 20rem; }
    .role-note { display: block; padding: 0.5rem 1rem; border: 1px solid var(--badge-admin-line); border-radius: var(--radius); background: var(--badge-admin-bg); color: var(--badge-admin-ink); font-size: var(--text-small); font-weight: 600; text-align: center; max-width: 20rem; }
  `,
})
export class MembershipButton {
  private readonly api = inject(MembershipApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly mine = inject(MyCommunities);

  readonly community = input.required<CommunityResponse>();
  /** Fired after the server accepted a join, leave or cancel, so the page can reload the community. */
  readonly changed = output<void>();

  protected readonly busy = signal(false);
  protected readonly error = signal<string | null>(null);
  protected readonly state = computed(() => membershipState(this.community(), this.auth.isLoggedIn()));

  protected signIn(): void {
    void this.router.navigate(['/login'], { queryParams: { returnUrl: this.router.url } });
  }

  protected join(): void {
    this.run(this.api.join(this.community().slug));
  }

  protected leave(): void {
    this.run(this.api.leave(this.community().slug));
  }

  private run(request: Observable<unknown>): void {
    if (this.busy()) {
      return;
    }
    this.busy.set(true);
    this.error.set(null);
    request.pipe(finalize(() => this.busy.set(false))).subscribe({
      next: () => {
        this.mine.refresh();
        this.changed.emit();
      },
      error: (err: unknown) => this.error.set(describeError(err).summary),
    });
  }
}
