import { Component, input } from '@angular/core';
import { RouterLink } from '@angular/router';

/** Placeholder: the feed arrives in the next checkpoint. */
@Component({
  selector: 'app-community-page',
  imports: [RouterLink],
  template: `
    <h1>c/{{ slug() }}</h1>
    <p class="muted">The feed for this community arrives in the next checkpoint.</p>
    <p><a routerLink="/">All communities</a></p>
  `,
})
export class CommunityPage {
  /** Bound from the :slug route parameter. */
  readonly slug = input.required<string>();
}
