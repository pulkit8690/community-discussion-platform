import { Component, inject, signal } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { HttpErrorResponse } from '@angular/common/http';
import { Router, RouterLink } from '@angular/router';
import { finalize } from 'rxjs';
import { CommunitiesApi } from '../../api/communities-api';
import { Visibility } from '../../api/api-types';
import { AuthService } from '../../core/auth.service';
import { MyCommunities } from '../../core/my-communities';
import { ErrorView, describeError } from '../../core/problem';

/** The server's rule for a slug: 3 to 21 of lowercase letters, digits, underscore. */
export const SLUG_PATTERN = /^[a-z0-9_]{3,21}$/;
/** Words the server refuses as slugs (they would collide with app routes or read as system pages). */
export const RESERVED_SLUGS = ['all', 'popular', 'home', 'new', 'create', 'submit', 'search', 'login', 'register'];
export const MAX_NAME_LENGTH = 50;
export const MAX_DESCRIPTION_LENGTH = 500;

/** What is wrong with a slug as typed, in a sentence, or null when it is fine. Checked live as the person types. */
export function slugProblem(slug: string): string | null {
  if (slug.length === 0) {
    return 'Choose a slug.';
  }
  if (/[^a-z0-9_]/.test(slug)) {
    return 'Use only lowercase letters, digits and underscore (_).';
  }
  if (slug.length < 3 || slug.length > 21) {
    return 'Use 3 to 21 characters.';
  }
  if (RESERVED_SLUGS.includes(slug)) {
    return `"${slug}" is reserved; choose another.`;
  }
  return null;
}

/** Create a community. The caller becomes its owner; on success the person lands on its page. */
@Component({
  selector: 'app-create-community-page',
  imports: [ReactiveFormsModule, RouterLink],
  templateUrl: './create-community-page.html',
  styleUrl: './create-community-page.css',
})
export class CreateCommunityPage {
  private readonly api = inject(CommunitiesApi);
  private readonly router = inject(Router);
  private readonly fb = inject(NonNullableFormBuilder);
  private readonly mine = inject(MyCommunities);
  protected readonly auth = inject(AuthService);

  protected readonly maxName = MAX_NAME_LENGTH;
  protected readonly maxDescription = MAX_DESCRIPTION_LENGTH;
  protected readonly form = this.fb.group({
    slug: ['', [Validators.required, (c: { value: string }) => (slugProblem(c.value) === null ? null : { slug: true })]],
    name: ['', [Validators.required, Validators.pattern(/\S/), Validators.maxLength(MAX_NAME_LENGTH)]],
    description: ['', [Validators.maxLength(MAX_DESCRIPTION_LENGTH)]],
    visibility: ['PUBLIC' as Visibility],
  });
  /** Set when the server answered 409 for the slug typed; cleared as soon as the slug changes. */
  protected readonly takenSlug = signal<string | null>(null);
  protected readonly submitting = signal(false);
  protected readonly error = signal<ErrorView | null>(null);

  /** Live: shown as soon as the person has typed something, not only after they leave the field. */
  protected slugError(): string | null {
    const control = this.form.controls.slug;
    if (control.value === this.takenSlug()) {
      return `"${control.value}" is already taken (a deleted community keeps its slug). Choose another.`;
    }
    return control.value.length === 0 && !control.touched ? null : slugProblem(control.value);
  }

  protected submit(): void {
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    this.submitting.set(true);
    this.error.set(null);
    const { slug, name, description, visibility } = this.form.getRawValue();
    this.api
      .create({ slug, name: name.trim(), description: description.trim() || undefined, visibility })
      .pipe(finalize(() => this.submitting.set(false)))
      .subscribe({
        next: (created) => {
          this.mine.refresh(); // the new community appears in the sidebar with an owner badge
          void this.router.navigate(['/c', created.slug]);
        },
        error: (err: unknown) => {
          if (err instanceof HttpErrorResponse && err.status === 409) {
            this.takenSlug.set(slug); // inline, next to the field, instead of a banner
          } else {
            this.error.set(describeError(err));
          }
        },
      });
  }
}
