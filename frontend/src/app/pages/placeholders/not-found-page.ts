import { Component } from '@angular/core';
import { RouterLink } from '@angular/router';

@Component({
  selector: 'app-not-found-page',
  imports: [RouterLink],
  template: `
    <h1>Page not found</h1>
    <p class="muted">There is nothing at this address.</p>
    <p><a routerLink="/communities">Back to the communities</a></p>
  `,
})
export class NotFoundPage {}
