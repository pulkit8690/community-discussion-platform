import { Component, input } from '@angular/core';
import { RouterLink } from '@angular/router';

/** Placeholder: the thread arrives in the next checkpoint. */
@Component({
  selector: 'app-post-page',
  imports: [RouterLink],
  template: `
    <h1>Post {{ id() }}</h1>
    <p class="muted">The thread for this post arrives in the next checkpoint.</p>
    <p><a routerLink="/">All communities</a></p>
  `,
})
export class PostPage {
  /** Bound from the :id route parameter. */
  readonly id = input.required<string>();
}
