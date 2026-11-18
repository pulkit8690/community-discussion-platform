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
        <li><a routerLink="/" routerLinkActive="is-active" [routerLinkActiveOptions]="{ exact: true }" (click)="navigated.emit()">Home</a></li>
        <li><a routerLink="/popular" routerLinkActive="is-active" (click)="navigated.emit()">Popular</a></li>
        <li><a routerLink="/communities" routerLinkActive="is-active" (click)="navigated.emit()">All communities</a></li>
      </ul>

      <h2 class="side__heading">Your communities</h2>
      @if (!auth.isLoggedIn()) {
        <p class="side__hint"><a routerLink="/login" (click)="navigated.emit()">Log in</a> to see the communities you joined.</p>
      } @else {
        <ul class="side__list" data-testid="my-communities">
          @for (c of mine.mine(); track c.id) {
            <li>
              <a [routerLink]="['/c', c.slug]" routerLinkActive="is-active" (click)="navigated.emit()">
                <span class="side__name">c/{{ c.slug }}</span>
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
