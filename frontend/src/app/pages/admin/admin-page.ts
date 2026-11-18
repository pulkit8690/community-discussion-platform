import { HttpErrorResponse } from '@angular/common/http';
import { Component, computed, effect, inject, input, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { finalize } from 'rxjs';
import { CommunitiesApi } from '../../api/communities-api';
import { ConfirmDialog } from '../../components/confirm-dialog';
import { AuthService } from '../../core/auth.service';
import { MyCommunities } from '../../core/my-communities';
import { describeError } from '../../core/problem';
import { JoinRequestsTab } from './join-requests-tab';
import { MembersTab } from './members-tab';
import { ReportsTab } from './reports-tab';

export type AdminTab = 'members' | 'requests' | 'reports';

/**
 * /c/:slug/admin for the owner and the admins. The page decides what to OFFER from the caller's own membership row; the
 * server decides what is ALLOWED (everything here is checked again there, and a plain member or an outsider gets 403 from
 * the admin endpoints even if they call them directly). Deleting the community is the owner's alone.
 */
@Component({
  selector: 'app-admin-page',
  imports: [RouterLink, MembersTab, JoinRequestsTab, ReportsTab, ConfirmDialog],
  styleUrl: './admin-page.css',
  template: `
    <p class="crumbs"><a routerLink="/communities">Communities</a> / <a [routerLink]="['/c', slug()]">c/{{ slug() }}</a> / <span>Manage</span></p>
    <h1>Manage c/{{ slug() }}</h1>

    @if (!auth.isLoggedIn()) {
      <p><a routerLink="/login" [queryParams]="{ returnUrl: '/c/' + slug() + '/admin' }">Log in</a> to manage a community.</p>
    } @else if (community.hasValue()) {
      @let c = community.value();
      @if (!role()) {
        <div class="alert" role="alert" data-testid="no-access">
          <p>Only the owner and the admins of this community can manage it.</p>
        </div>
        <p><a [routerLink]="['/c', slug()]">Back to the community</a></p>
      } @else {
        <div class="tabs" role="tablist" aria-label="Management sections">
          <button role="tab" type="button" id="tab-members" [attr.aria-selected]="tab() === 'members'" aria-controls="panel" (click)="tab.set('members')">Members@if (c.memberCount !== null) { <span class="tab__count">{{ c.memberCount }}</span> }</button>
          @if (c.visibility === 'PRIVATE') {
            <button role="tab" type="button" id="tab-requests" [attr.aria-selected]="tab() === 'requests'" aria-controls="panel" (click)="tab.set('requests')">Join requests</button>
          }
          <button role="tab" type="button" id="tab-reports" [attr.aria-selected]="tab() === 'reports'" aria-controls="panel" (click)="tab.set('reports')">Reports</button>
        </div>
        <div id="panel" role="tabpanel" [attr.aria-labelledby]="'tab-' + tab()">
          @switch (tab()) {
            @case ('members') { <app-members-tab [slug]="slug()" [myRole]="role()!" /> }
            @case ('requests') { <app-join-requests-tab [slug]="slug()" /> }
            @case ('reports') { <app-reports-tab [slug]="slug()" /> }
          }
        </div>

        @if (role() === 'OWNER') {
          <section class="danger" aria-labelledby="danger-title">
            <h2 id="danger-title">Danger zone</h2>
            <p class="muted">Deleting the community removes its feed and posts from view. The slug stays reserved. This cannot be undone.</p>
            <button class="btn btn--danger" type="button" data-testid="delete-community" (click)="deleting.set(true)">Delete community</button>
          </section>
        }
      }
    } @else if (community.error()) {
      <div class="alert" role="alert"><p>{{ errorText() }}</p></div>
    } @else {
      <p class="muted" role="status">Loading…</p>
    }

    @if (deleting() && community.hasValue()) {
      <app-confirm-dialog
        heading="Delete this community?"
        message="Its feed and every post in it stop being available, and it leaves the list. The slug stays reserved, so it cannot be created again. This cannot be undone."
        confirmLabel="Delete community"
        [requireText]="community.value().name"
        [busy]="deleteBusy()"
        [error]="deleteError()"
        (confirmed)="confirmDelete()"
        (cancelled)="deleting.set(false)"
      />
    }
  `,
})
export class AdminPage {
  private readonly communitiesApi = inject(CommunitiesApi);
  private readonly router = inject(Router);
  private readonly mine = inject(MyCommunities);
  protected readonly auth = inject(AuthService);

  readonly slug = input.required<string>();

  protected readonly community = rxResource({
    params: () => ({ slug: this.slug(), user: this.auth.user()?.id ?? null }),
    stream: ({ params }) => this.communitiesApi.get(params.slug),
  });
  protected readonly tab = signal<AdminTab>('members');
  protected readonly deleting = signal(false);
  protected readonly deleteBusy = signal(false);
  protected readonly deleteError = signal<string | null>(null);

  /** The caller's role when they are an active OWNER or ADMIN, else null (the page then offers nothing). */
  protected readonly role = computed(() => {
    const mine = this.community.hasValue() ? this.community.value().myMembership : null;
    return mine !== null && mine.status === 'ACTIVE' && (mine.role === 'OWNER' || mine.role === 'ADMIN') ? mine.role : null;
  });

  protected readonly errorText = computed(() => {
    const e = this.community.error();
    return e === undefined ? '' : describeError(e).summary;
  });

  constructor() {
    effect(() => {
      const error = this.community.error();
      if (error instanceof HttpErrorResponse && error.status === 404) {
        void this.router.navigateByUrl('/not-found', { skipLocationChange: true });
      }
    });
  }

  protected confirmDelete(): void {
    if (this.deleteBusy()) {
      return;
    }
    this.deleteBusy.set(true);
    this.deleteError.set(null);
    this.communitiesApi
      .delete(this.slug())
      .pipe(finalize(() => this.deleteBusy.set(false)))
      .subscribe({
        next: () => {
          this.deleting.set(false);
          this.mine.refresh();
          void this.router.navigateByUrl('/communities');
        },
        error: (err: unknown) => this.deleteError.set(describeError(err).summary),
      });
  }
}
