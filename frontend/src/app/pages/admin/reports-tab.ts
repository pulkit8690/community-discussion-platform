import { Component, inject, input, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { ReportView } from '../../api/api-types';
import { ReportApi } from '../../api/report-api';
import { TimeAgo } from '../../components/time-ago';
import { describeError } from '../../core/problem';

/** Open reports on posts and comments in this community. Dismiss closes a report; Remove removes the content and closes it. */
@Component({
  selector: 'app-reports-tab',
  imports: [RouterLink, TimeAgo],
  template: `
    @if (error(); as message) {
      <div class="alert" role="alert"><p>{{ message }}</p></div>
    }
    @if (reports.error(); as e) {
      <div class="alert" role="alert"><p>{{ describe(e) }}</p></div>
      <button class="btn btn--quiet" type="button" (click)="reports.reload()">Try again</button>
    } @else if (reports.hasValue()) {
      @if (reports.value().items.length === 0) {
        <p class="empty" data-testid="no-reports">No open reports.</p>
      } @else {
        <ul class="rows" data-testid="reports">
          @for (r of reports.value().items; track r.id) {
            <li class="rows__item rows__item--tall">
              <div>
                <p class="rows__line">
                  <strong>{{ r.targetType === 'POST' ? 'Post' : 'Comment' }}</strong> reported for <strong>{{ reason(r) }}</strong>
                  by u/{{ r.reporter }} <app-time-ago [iso]="r.createdAt" />
                </p>
                @if (r.excerpt) {
                  <p class="rows__excerpt">
                    @if (r.postId !== null) {
                      <a [routerLink]="['/posts', r.postId]">{{ r.excerpt }}</a>
                    } @else {
                      {{ r.excerpt }}
                    }
                  </p>
                } @else {
                  <p class="muted">The content is already gone.</p>
                }
                @if (r.details) {
                  <p class="muted">"{{ r.details }}"</p>
                }
              </div>
              <span class="rows__actions">
                <button class="btn btn--quiet btn--small" type="button" [disabled]="busy()" (click)="resolve(r, 'DISMISS')" [attr.aria-label]="'Dismiss report ' + r.id">Dismiss</button>
                <button class="btn btn--danger btn--small" type="button" [disabled]="busy() || !r.excerpt" (click)="resolve(r, 'REMOVE')" [attr.aria-label]="'Remove the reported content of report ' + r.id">Remove content</button>
              </span>
            </li>
          }
        </ul>
      }
    } @else {
      <p class="muted" role="status">Loading reports…</p>
    }
  `,
})
export class ReportsTab {
  private readonly api = inject(ReportApi);

  readonly slug = input.required<string>();

  protected readonly reports = rxResource({
    params: () => ({ slug: this.slug() }),
    stream: ({ params }) => this.api.list(params.slug, 'OPEN', 0),
  });
  protected readonly busy = signal(false);
  protected readonly error = signal<string | null>(null);

  protected describe(e: unknown): string {
    return describeError(e).summary;
  }

  protected reason(r: ReportView): string {
    return r.reason.toLowerCase().replace('_', '-');
  }

  protected resolve(r: ReportView, action: 'DISMISS' | 'REMOVE'): void {
    this.busy.set(true);
    this.error.set(null);
    this.api.resolve(r.id, action).subscribe({
      next: () => {
        this.busy.set(false);
        this.reports.reload();
      },
      error: (e: unknown) => {
        this.busy.set(false);
        this.error.set(describeError(e).summary);
        this.reports.reload();
      },
    });
  }
}
