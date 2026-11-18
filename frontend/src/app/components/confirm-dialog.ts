import { Component, ElementRef, afterNextRender, computed, input, output, signal, viewChild } from '@angular/core';

let nextId = 0;

/**
 * A modal confirmation. It only reports what the person chose; the page that opened it does the request and passes
 * `busy` and `error` back in. With `requireText` the confirm button stays disabled until that exact text is typed
 * (used to delete a community: type its name). Escape and a click on the backdrop cancel, unless a request is in flight.
 */
@Component({
  selector: 'app-confirm-dialog',
  styleUrl: './confirm-dialog.css',
  template: `
    <div class="backdrop" (click)="cancel()">
      <div
        class="dialog"
        role="dialog"
        aria-modal="true"
        [attr.aria-labelledby]="id + '-title'"
        [attr.aria-describedby]="id + '-message'"
        (click)="$event.stopPropagation()"
        (keydown.escape)="cancel()"
      >
        <h2 class="dialog__title" [id]="id + '-title'">{{ heading() }}</h2>
        <p class="dialog__message" [id]="id + '-message'">{{ message() }}</p>
        @if (requireText(); as required) {
          <div class="field">
            <label [for]="id + '-confirm'">Type <strong>{{ required }}</strong> to confirm</label>
            <input
              #typed
              [id]="id + '-confirm'"
              type="text"
              autocomplete="off"
              [value]="typedText()"
              (input)="typedText.set($any($event.target).value)"
            />
          </div>
        }
        @if (error(); as message) {
          <div class="alert" role="alert"><p>{{ message }}</p></div>
        }
        <div class="form-actions form-actions--tight">
          <button #confirmButton class="btn btn--danger" type="button" [disabled]="!canConfirm()" (click)="confirmed.emit()">
            {{ busy() ? busyLabel() : confirmLabel() }}
          </button>
          <button class="btn btn--quiet" type="button" [disabled]="busy()" (click)="cancel()">Cancel</button>
        </div>
      </div>
    </div>
  `,
})
export class ConfirmDialog {
  readonly heading = input.required<string>();
  readonly message = input.required<string>();
  readonly confirmLabel = input('Delete');
  /** What the confirm button says while the request runs. */
  readonly busyLabel = input('Deleting…');
  /** When set, this exact text must be typed before the confirm button works. */
  readonly requireText = input<string | null>(null);
  readonly busy = input(false);
  readonly error = input<string | null>(null);

  readonly confirmed = output<void>();
  readonly cancelled = output<void>();

  protected readonly id = `confirm-dialog-${nextId++}`;
  protected readonly typedText = signal('');
  protected readonly canConfirm = computed(() => {
    const required = this.requireText();
    return !this.busy() && (required === null || this.typedText() === required);
  });

  private readonly typed = viewChild<ElementRef<HTMLInputElement>>('typed');
  private readonly confirmButton = viewChild<ElementRef<HTMLButtonElement>>('confirmButton');

  constructor() {
    // keyboard users land inside the dialog: on the text box when one is needed, else on the confirm button
    afterNextRender(() => (this.typed() ?? this.confirmButton())?.nativeElement.focus());
  }

  protected cancel(): void {
    if (!this.busy()) {
      this.cancelled.emit();
    }
  }
}
