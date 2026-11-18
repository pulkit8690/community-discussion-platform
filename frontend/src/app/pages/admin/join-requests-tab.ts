import { Component, inject, input, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { JoinDecision } from '../../api/api-types';
import { MembershipApi } from '../../api/membership-api';
import { TimeAgo } from '../../components/time-ago';
import { describeError } from '../../core/problem';

/** Pending join requests of a private community: approve makes the person a member, reject deletes the request. */
@Component({
  selector: 'app-join-requests-tab',
  imports: [TimeAgo],
  template: `
    @if (error(); as message) {
      <div class="alert" role="alert"><p>{{ message }}</p></div>
    }
    @if (requests.error(); as e) {
      <div class="alert" role="alert"><p>{{ describe(e) }}</p></div>
      <button class="btn btn--quiet" type="button" (click)="requests.reload()">Try again</button>
    } @else if (requests.hasValue()) {
      @if (requests.value().length === 0) {
        <p class="empty" data-testid="no-requests">No one is waiting to join.</p>
      } @else {
        <ul class="rows" data-testid="join-requests">
          @for (r of requests.value(); track r.username) {
            <li class="rows__item">
              <span class="rows__who"><span class="avatar" aria-hidden="true">{{ r.username.charAt(0).toUpperCase() }}</span><span>u/{{ r.username }} <span class="muted">asked <app-time-ago [iso]="r.requestedAt" /></span></span></span>
              <span class="rows__actions">
                <button class="btn btn--small" type="button" [disabled]="busy()" (click)="decide(r.username, 'APPROVE')" [attr.aria-label]="'Approve ' + r.username">Approve</button>
                <button class="btn btn--quiet btn--small" type="button" [disabled]="busy()" (click)="decide(r.username, 'REJECT')" [attr.aria-label]="'Reject ' + r.username">Reject</button>
              </span>
            </li>
          }
        </ul>
      }
    } @else {
      <p class="muted" role="status">Loading requests…</p>
    }
  `,
})
export class JoinRequestsTab {
  private readonly api = inject(MembershipApi);

  readonly slug = input.required<string>();

  protected readonly requests = rxResource({
    params: () => ({ slug: this.slug() }),
    stream: ({ params }) => this.api.joinRequests(params.slug),
  });
  protected readonly busy = signal(false);
  protected readonly error = signal<string | null>(null);

  protected describe(e: unknown): string {
    return describeError(e).summary;
  }

  protected decide(username: string, decision: JoinDecision): void {
    this.busy.set(true);
    this.error.set(null);
    this.api.decide(this.slug(), username, decision).subscribe({
      next: () => {
        this.busy.set(false);
        this.requests.reload();
      },
      error: (e: unknown) => {
        this.busy.set(false);
        this.error.set(describeError(e).summary);
        this.requests.reload();
      },
    });
  }
}
