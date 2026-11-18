import { Component, inject, output } from '@angular/core';
import { RouterLink, RouterLinkActive } from '@angular/router';
import { AuthService } from '../core/auth.service';
import { MyCommunities } from '../core/my-communities';

/** Home, Popular, the signed-in person's own communities with a role badge, and Create community. */
@Component({
  selector: 'app-left-sidebar',
  imports: [RouterLink, RouterLinkActive],
  styleUrl: './left-sidebar.css',
  template: `
    <nav class="side" aria-label="Main">
      <ul class="side__list">
        <li><a routerLink="/" routerLinkActive="is-active" [routerLinkActiveOptions]="{ exact: true }" (click)="navigated.emit()"><svg class="side__icon" viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true" focusable="false"><path d="M3 9.5 10 3l7 6.5V17h-4.5v-4.5h-5V17H3z" /></svg>Home</a></li>
        <li><a routerLink="/popular" routerLinkActive="is-active" (click)="navigated.emit()"><svg class="side__icon" viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true" focusable="false"><path d="M10 2.5c.5 3-2.5 4-2.5 7a2.5 2.5 0 0 0 5 0c0-1-.4-1.6-.4-1.6C14 9 15.5 10.5 15.5 12.5a5.5 5.5 0 0 1-11 0C4.5 8 9 6.5 10 2.5z" /></svg>Popular</a></li>
        <li><a routerLink="/communities" routerLinkActive="is-active" (click)="navigated.emit()"><svg class="side__icon" viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true" focusable="false"><circle cx="10" cy="10" r="2" /><circle cx="4" cy="5" r="1.6" /><circle cx="16" cy="5" r="1.6" /><circle cx="10" cy="17" r="1.6" /><path d="m5.3 6 3.3 2.6m6-2.6-3.3 2.6M10 12v3.4" /></svg>All communities</a></li>
      </ul>

      <h2 class="side__heading">Your communities</h2>
      @if (!auth.isLoggedIn()) {
        <p class="side__hint"><a routerLink="/login" (click)="navigated.emit()">Log in</a> to see the communities you joined.</p>
      } @else {
        <ul class="side__list" data-testid="my-communities">
          @for (c of mine.mine(); track c.id) {
            <li>
              <a [routerLink]="['/c', c.slug]" routerLinkActive="is-active" (click)="navigated.emit()">
                <span class="side__name" [attr.title]="'c/' + c.slug">c/{{ c.slug }}</span>
                @if (c.visibility === 'PRIVATE') {
                  <span class="badge badge--private" title="Private community">private</span>
                }
                @if (c.myMembership?.role === 'OWNER') {
                  <span class="badge badge--owner">owner</span>
                } @else if (c.myMembership?.role === 'ADMIN') {
                  <span class="badge badge--admin">admin</span>
                }
              </a>
            </li>
          } @empty {
            <li class="side__hint">You have not joined any yet.</li>
          }
        </ul>
      }
      <a class="btn btn--small side__create" routerLink="/create-community" (click)="navigated.emit()">Create community</a>
    </nav>
  `,
})
export class LeftSidebar {
  protected readonly auth = inject(AuthService);
  protected readonly mine = inject(MyCommunities);
  /** Fired on any link click, so the narrow-screen drawer can close itself. */
  readonly navigated = output<void>();
}
