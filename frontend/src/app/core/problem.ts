import { HttpErrorResponse } from '@angular/common/http';
import { FieldError, ProblemDetail } from '../api/api-types';

/** What a form shows for a failed request: one sentence, plus the rejected fields when the server named them. */
export interface ErrorView {
  summary: string;
  fieldErrors: FieldError[];
}

/**
 * Turns whatever a failed request threw into text a person can act on. The server's own `detail` is used when there
 * is one (it is a fixed, safe sentence such as "An account with this email already exists."); a 400 validation
 * error additionally lists `field: message` pairs. Network failures and 5xx get a generic line.
 */
export function describeError(error: unknown): ErrorView {
  if (!(error instanceof HttpErrorResponse)) {
    return { summary: 'Something went wrong. Please try again.', fieldErrors: [] };
  }
  if (error.status === 0) {
    return { summary: 'Cannot reach the server. Is the API running?', fieldErrors: [] };
  }
  const problem = asProblem(error.error);
  if (error.status >= 500) {
    return { summary: `The server had a problem (HTTP ${error.status}). Please try again in a moment.`, fieldErrors: [] };
  }
  if (problem === null) {
    return { summary: `The request failed (HTTP ${error.status}).`, fieldErrors: [] };
  }
  return {
    summary: problem.detail ?? problem.title ?? `The request failed (HTTP ${error.status}).`,
    fieldErrors: problem.errors ?? [],
  };
}

function asProblem(body: unknown): ProblemDetail | null {
  return typeof body === 'object' && body !== null ? (body as ProblemDetail) : null;
}
