import { Component, inject, signal } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { finalize } from 'rxjs';
import { AuthService } from '../../core/auth.service';
import { ErrorView, describeError } from '../../core/problem';

/** The server's rule: 3 to 20 of letters, digits, underscore, hyphen. Taken exactly as typed (no trimming). */
export const USERNAME_PATTERN = /^[A-Za-z0-9_-]{3,20}$/;

@Component({
  selector: 'app-register-page',
  imports: [ReactiveFormsModule, RouterLink],
  templateUrl: './register-page.html',
})
export class RegisterPage {
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly fb = inject(NonNullableFormBuilder);

  protected readonly form = this.fb.group({
    email: ['', [Validators.required, Validators.email, Validators.maxLength(255)]],
    username: ['', [Validators.required, Validators.pattern(USERNAME_PATTERN)]],
    password: ['', [Validators.required, Validators.minLength(8)]],
  });
  protected readonly submitting = signal(false);
  protected readonly error = signal<ErrorView | null>(null);

  /** The one sentence under the username field, chosen by what is wrong with it. */
  protected usernameProblem(): string | null {
    const control = this.form.controls.username;
    if (!control.touched || control.valid) {
      return null;
    }
    const value = control.value;
    if (value.length === 0) {
      return 'Choose a username.';
    }
    if (value.length < 3 || value.length > 20) {
      return 'Use 3 to 20 characters.';
    }
    return 'Use only letters, digits, underscore (_) and hyphen (-).';
  }

  protected submit(): void {
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    this.submitting.set(true);
    this.error.set(null);
    const { email, username, password } = this.form.getRawValue();
    // registers, then logs in with the same credentials, so you land on the home page signed in
    this.auth
      .register(email.trim(), username, password)
      .pipe(finalize(() => this.submitting.set(false)))
      .subscribe({
        next: () => void this.router.navigateByUrl('/'),
        error: (err: unknown) => this.error.set(describeError(err)),
      });
  }
}
