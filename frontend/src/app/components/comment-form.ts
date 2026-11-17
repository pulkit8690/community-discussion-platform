import { Component, inject, input, output, signal } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { finalize } from 'rxjs';
import { ThreadApi } from '../api/thread-api';
import { ErrorView, describeError } from '../core/problem';

export const MAX_COMMENT_LENGTH = 10_000;

/** A comment on a post, or a reply to a top-level comment. It posts, then tells its parent so the thread is re-fetched. */
@Component({
  selector: 'app-comment-form',
  imports: [ReactiveFormsModule],
  templateUrl: './comment-form.html',
})
export class CommentForm {
  private readonly api = inject(ThreadApi);
  private readonly fb = inject(NonNullableFormBuilder);

  /** 'comment': targetId is a post id. 'reply': targetId is a top-level comment id. */
  readonly mode = input.required<'comment' | 'reply'>();
  readonly targetId = input.required<number>();
  readonly cancellable = input(false);

  readonly posted = output<void>();
  readonly cancelled = output<void>();

  protected readonly max = MAX_COMMENT_LENGTH;
  protected readonly form = this.fb.group({
    body: ['', [Validators.required, Validators.pattern(/\S/), Validators.maxLength(MAX_COMMENT_LENGTH)]],
  });
  protected readonly submitting = signal(false);
  protected readonly error = signal<ErrorView | null>(null);

  protected submit(): void {
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    this.submitting.set(true);
    this.error.set(null);
    const request = { body: this.form.getRawValue().body };
    const call =
      this.mode() === 'comment' ? this.api.addComment(this.targetId(), request) : this.api.addReply(this.targetId(), request);
    call.pipe(finalize(() => this.submitting.set(false))).subscribe({
      next: () => {
        this.form.reset();
        this.posted.emit();
      },
      error: (err: unknown) => this.error.set(describeError(err)),
    });
  }
}
