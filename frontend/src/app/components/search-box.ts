import { Component, inject, signal } from '@angular/core';
import { NavigationEnd, Router } from '@angular/router';
import { filter } from 'rxjs';

/** The header search box: submitting goes to /search?q=..., and the box shows the query of the page you are on. */
@Component({
  selector: 'app-search-box',
  styleUrl: './search-box.css',
  template: `
    <form class="search" role="search" (submit)="submit($event)">
      <input
        class="search__input"
        type="search"
        name="q"
        placeholder="Search posts"
        aria-label="Search posts"
        autocomplete="off"
        maxlength="200"
        [value]="text()"
        (input)="text.set($any($event.target).value)"
      />
    </form>
  `,
})
export class SearchBox {
  private readonly router = inject(Router);

  protected readonly text = signal(this.queryOf(this.router.url));

  constructor() {
    this.router.events.pipe(filter((e): e is NavigationEnd => e instanceof NavigationEnd)).subscribe((e) => {
      this.text.set(this.queryOf(e.urlAfterRedirects));
    });
  }

  protected submit(event: Event): void {
    event.preventDefault();
    const q = this.text().trim();
    if (q.length > 0) {
      void this.router.navigate(['/search'], { queryParams: { q } });
    }
  }

  /** The q parameter when we are on the search page, else an empty box. */
  private queryOf(url: string): string {
    const tree = this.router.parseUrl(url);
    return url.startsWith('/search') ? (tree.queryParams['q'] ?? '') : '';
  }
}
