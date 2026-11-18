import { Component, computed, inject, input, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { MemberRole, MemberView } from '../../api/api-types';
import { MembershipApi } from '../../api/membership-api';
import { TimeAgo } from '../../components/time-ago';
import { describeError } from '../../core/problem';

/**
 * The active members. The owner can change a member between MEMBER and ADMIN and can remove anyone but themselves; an admin
 * can remove plain members only (the server enforces both rules; the page just does not offer what would be refused).
 */
@Component({
  selector: 'app-members-tab',
  imports: [TimeAgo],
  template: `
    @if (error(); as message) {
      <div class="alert" role="alert"><p>{{ message }}</p></div>
    }
    @if (members.error(); as e) {
      <div class="alert" role="alert"><p>{{ describe(e) }}</p></div>
      <button class="btn btn--quiet" type="button" (click)="members.reload()">Try again</button>
    } @else if (members.hasValue()) {
      <div class="table-wrap">
      <table class="table" data-testid="members-table">
        <caption class="visually-hidden">Members of this community</caption>
        <thead>
          <tr><th scope="col">Member</th><th scope="col">Role</th><th scope="col">Since</th><th scope="col"><span class="visually-hidden">Actions</span></th></tr>
        </thead>
        <tbody>
          @for (m of members.value(); track m.username) {
            <tr>
              <th scope="row"><span class="avatar" aria-hidden="true">{{ m.username.charAt(0).toUpperCase() }}</span>u/{{ m.username }}</th>
              <td>
                @if (isOwner() && m.role !== 'OWNER') {
                  <select [attr.aria-label]="'Role of ' + m.username" [value]="m.role" (change)="setRole(m, $any($event.target).value)">
                    <option value="MEMBER">Member</option>
                    <option value="ADMIN">Admin</option>
                  </select>
                } @else {
                  <span class="pill" [class.pill--admin]="m.role !== 'MEMBER'">{{ label(m.role) }}</span>
                }
              </td>
              <td><app-time-ago [iso]="m.since" /></td>
              <td>
                @if (canRemove(m)) {
                  <button class="btn btn--quiet btn--small" type="button" [disabled]="busy()" (click)="remove(m)" [attr.aria-label]="'Remove ' + m.username">Remove</button>
                }
              </td>
            </tr>
          }
        </tbody>
      </table>
      </div>
    } @else {
      <p class="muted" role="status">Loading members…</p>
    }
  `,
})
export class MembersTab {
  private readonly api = inject(MembershipApi);

  readonly slug = input.required<string>();
  /** The caller's own role, which decides what is offered. */
  readonly myRole = input.required<MemberRole>();

  protected readonly members = rxResource({
    params: () => ({ slug: this.slug() }),
    stream: ({ params }) => this.api.members(params.slug),
  });
  protected readonly busy = signal(false);
  protected readonly error = signal<string | null>(null);
  protected readonly isOwner = computed(() => this.myRole() === 'OWNER');

  protected describe(e: unknown): string {
    return describeError(e).summary;
  }

  protected label(role: MemberRole): string {
    return role === 'OWNER' ? 'Owner' : role === 'ADMIN' ? 'Admin' : 'Member';
  }

  protected canRemove(m: MemberView): boolean {
    return m.role !== 'OWNER' && (this.isOwner() || m.role === 'MEMBER');
  }

  protected setRole(m: MemberView, role: MemberRole): void {
    this.act(this.api.changeRole(this.slug(), m.username, role));
  }

  protected remove(m: MemberView): void {
    this.act(this.api.removeMember(this.slug(), m.username));
  }

  private act(request: { subscribe: (o: { next: () => void; error: (e: unknown) => void }) => unknown }): void {
    this.busy.set(true);
    this.error.set(null);
    request.subscribe({
      next: () => {
        this.busy.set(false);
        this.members.reload();
      },
      error: (e: unknown) => {
        this.busy.set(false);
        this.error.set(describeError(e).summary);
        this.members.reload();
      },
    });
  }
}
