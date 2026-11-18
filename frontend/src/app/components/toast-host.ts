import { Component, inject } from '@angular/core';
import { ToastService } from '../core/toast';

/** Renders the toasts, bottom right (bottom centre on a narrow screen). Mounted once, in the app shell. */
@Component({
  selector: 'app-toast-host',
  styleUrl: './toast-host.css',
  template: `
    <div class="toasts" aria-live="polite" aria-atomic="false">
      @for (t of toasts.toasts(); track t.id) {
        <div class="toast" [class.toast--error]="t.kind === 'error'" [class.toast--success]="t.kind === 'success'"
             [attr.role]="t.kind === 'error' ? 'alert' : 'status'" data-testid="toast">
          <span>{{ t.text }}</span>
          <button type="button" class="toast__close" aria-label="Dismiss" (click)="toasts.dismiss(t.id)">×</button>
        </div>
      }
    </div>
  `,
})
export class ToastHost {
  protected readonly toasts = inject(ToastService);
}
