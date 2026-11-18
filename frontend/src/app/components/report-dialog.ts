import { Component, ElementRef, afterNextRender, inject, input, output, signal, viewChild } from '@angular/core';
import { finalize } from 'rxjs';
import { ReportReason } from '../api/api-types';
import { ReportApi } from '../api/report-api';
import { describeError } from '../core/problem';
import { ToastService } from '../core/toast';

export const REPORT_REASONS: { value: ReportReason; label: string }[] = [
  { value: 'SPAM', label: 'Spam' },
  { value: 'HARASSMENT', label: 'Harassment' },
  { value: 'OFF_TOPIC', label: 'Off topic' },
  { value: 'OTHER', label: 'Something else' },
];

let nextId = 0;

/** A modal to report a post or comment to the community moderators: a reason, optional details (500 characters). */
@Component({
  selector: 'app-report-dialog',
  styleUrl: './confirm-dialog.css',
  template: `
    <div class="backdrop" (click)="cancel()">
      <div class="dialog" role="dialog" aria-modal="true" [attr.aria-labelledby]="id + '-title'" (click)="$event.stopPropagation()" (keydown.escape)="cancel()">
        <h2 class="dialog__title" [id]="id + '-title'">Report this {{ kind() === 'POST' ? 'post' : 'comment' }}</h2>
        <p class="dialog__message">The moderators of the community will see your report, with your name. The author does not.</p>
        <div class="field">
          <label [for]="id + '-reason'">Reason</label>
          <select #reasonField [id]="id + '-reason'" [value]="reason()" (change)="reason.set($any($event.target).value)">
            @for (r of reasons; track r.value) {
              <option [value]="r.value">{{ r.label }}</option>
            }
          </select>
        </div>
        <div class="field">
          <label [for]="id + '-details'">Details <span class="muted">(optional)</span></label>
          <textarea [id]="id + '-details'" rows="3" maxlength="500" [value]="details()" (input)="details.set($any($event.target).value)"></textarea>
        </div>
        @if (error(); as message) {
          <div class="alert" role="alert"><p>{{ message }}</p></div>
        }
        <div class="form-actions form-actions--tight">
          <button class="btn" type="button" [disabled]="busy()" (click)="send()">{{ busy() ? 'Sending…' : 'Send report' }}</button>
          <button class="btn btn--quiet" type="button" [disabled]="busy()" (click)="cancel()">Cancel</button>
        </div>
      </div>
    </div>
  `,
})
export class ReportDialog {
  private readonly api = inject(ReportApi);
  private readonly toast = inject(ToastService);

  readonly kind = input.required<'POST' | 'COMMENT'>();
  readonly targetId = input.required<number>();
  readonly closed = output<void>();

  protected readonly id = `report-${nextId++}`;
  protected readonly reasons = REPORT_REASONS;
  protected readonly reason = signal<ReportReason>('SPAM');
  protected readonly details = signal('');
  protected readonly busy = signal(false);
  protected readonly error = signal<string | null>(null);
  private readonly reasonField = viewChild<ElementRef<HTMLSelectElement>>('reasonField');

  constructor() {
    afterNextRender(() => this.reasonField()?.nativeElement.focus());
  }

  protected cancel(): void {
    if (!this.busy()) {
      this.closed.emit();
    }
  }

  protected send(): void {
    this.busy.set(true);
    this.error.set(null);
    const details = this.details().trim() || undefined;
    const request = this.kind() === 'POST' ? this.api.reportPost(this.targetId(), this.reason(), details) : this.api.reportComment(this.targetId(), this.reason(), details);
    request.pipe(finalize(() => this.busy.set(false))).subscribe({
      next: () => {
        this.toast.success('Thanks, the moderators have your report.');
        this.closed.emit();
      },
      error: (e: unknown) => this.error.set(describeError(e).summary),
    });
  }
}
