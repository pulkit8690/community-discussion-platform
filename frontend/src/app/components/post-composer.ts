import { Component, inject, input, signal } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { finalize } from 'rxjs';
import { ThreadApi } from '../api/thread-api';
import { AuthService } from '../core/auth.service';
import { ErrorView, describeError } from '../core/problem';

export const MAX_TITLE_LENGTH = 300;
export const MAX_BODY_LENGTH = 10_000;

/** Start a post in a community. Logged-out visitors get a link to log in that brings them back here. */
@Component({
  selector: 'app-post-composer',
  imports: [ReactiveFormsModule, RouterLink],
  templateUrl: './post-composer.html',
})
export class PostComposer {
  private readonly api = inject(ThreadApi);
  private readonly router = inject(Router);
  private readonly fb = inject(NonNullableFormBuilder);
  protected readonly auth = inject(AuthService);

  readonly slug = input.required<string>();

  protected readonly maxTitle = MAX_TITLE_LENGTH;
  protected readonly maxBody = MAX_BODY_LENGTH;
  protected readonly form = this.fb.group({
    title: ['', [Validators.required, Validators.pattern(/\S/), Validators.maxLength(MAX_TITLE_LENGTH)]],
    body: ['', [Validators.required, Validators.pattern(/\S/), Validators.maxLength(MAX_BODY_LENGTH)]],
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
    this.api
      .createPost(this.slug(), this.form.getRawValue())
      .pipe(finalize(() => this.submitting.set(false)))
      .subscribe({
        next: (post) => void this.router.navigate(['/posts', post.id]),
        error: (err: unknown) => this.error.set(describeError(err)),
      });
  }
}
