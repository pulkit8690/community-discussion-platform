import { Injectable, signal } from '@angular/core';

export type ToastKind = 'success' | 'error' | 'info';

export interface Toast {
  id: number;
  kind: ToastKind;
  text: string;
}

/**
 * Small notices that disappear by themselves (4 s, errors 7 s). At most four at once, oldest dropped first. They are announced
 * to screen readers by the host (polite for success and info, assertive for errors) and can be closed with their button.
 */
@Injectable({ providedIn: 'root' })
export class ToastService {
  private nextId = 1;
  readonly toasts = signal<Toast[]>([]);

  success(text: string): void {
    this.show('success', text);
  }

  error(text: string): void {
    this.show('error', text);
  }

  info(text: string): void {
    this.show('info', text);
  }

  dismiss(id: number): void {
    this.toasts.update((list) => list.filter((t) => t.id !== id));
  }

  private show(kind: ToastKind, text: string): void {
    const id = this.nextId++;
    this.toasts.update((list) => [...list, { id, kind, text }].slice(-4));
    setTimeout(() => this.dismiss(id), kind === 'error' ? 7000 : 4000);
  }
}
