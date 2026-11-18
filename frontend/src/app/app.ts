import { Component, computed, effect, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterLink, RouterOutlet } from '@angular/router';
import { filter, map } from 'rxjs';
import { LeftSidebar } from './components/left-sidebar';
import { SearchBox } from './components/search-box';
import { ToastHost } from './components/toast-host';
import { AuthService } from './core/auth.service';
import { MyCommunities } from './core/my-communities';

@Component({
  selector: 'app-root',
  imports: [RouterOutlet, RouterLink, SearchBox, LeftSidebar, ToastHost],
  templateUrl: './app.html',
  styleUrl: './app.css',
})
export class App {
  protected readonly auth = inject(AuthService);
  private readonly mine = inject(MyCommunities);
  private readonly router = inject(Router);

  /** The narrow-screen drawer. On a wide screen the sidebar is always visible and this is ignored. */
  protected readonly drawerOpen = signal(false);

  /** The first letter of the username, shown in the round avatar of the user menu (decoration only). */
  protected readonly initial = computed(() => (this.auth.user()?.username ?? '?').charAt(0).toUpperCase());

  private readonly url = toSignal(
    this.router.events.pipe(
      filter((e): e is NavigationEnd => e instanceof NavigationEnd),
      map((e) => e.urlAfterRedirects),
    ),
    { initialValue: this.router.url },
  );

  constructor() {
    this.auth.restore();
    // the sidebar follows the session: load the communities when the person signs in, forget them when they sign out
    effect(() => {
      if (this.auth.isLoggedIn()) {
        this.mine.refresh();
      } else {
        this.mine.clear();
      }
    });
  }

  /** "Create post" goes to the composer of the community being viewed, else to the list to pick one. */
  protected createPostLink(): string[] {
    const match = /^\/c\/([^/?#]+)/.exec(this.url());
    return match === null ? ['/communities'] : ['/c', decodeURIComponent(match[1])];
  }

  protected createPostFragment(): string | undefined {
    return /^\/c\/[^/?#]+/.test(this.url()) ? 'new-post' : undefined;
  }

  protected closeMenu(details: HTMLDetailsElement): void {
    details.open = false;
  }
}
