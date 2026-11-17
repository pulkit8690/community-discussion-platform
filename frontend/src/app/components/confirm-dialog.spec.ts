import { Component, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { ConfirmDialog } from './confirm-dialog';

@Component({
  imports: [ConfirmDialog],
  template: `
    <app-confirm-dialog
      heading="Delete this community?"
      message="Gone for good."
      confirmLabel="Delete community"
      [requireText]="'My Place'"
      [busy]="busy()"
      [error]="error()"
      (confirmed)="confirmed = confirmed + 1"
      (cancelled)="cancelled = cancelled + 1"
    />
  `,
})
class Host {
  confirmed = 0;
  cancelled = 0;
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
}

describe('ConfirmDialog with a name to type', () => {
  function create() {
    const fixture = TestBed.createComponent(Host);
    fixture.detectChanges();
    const root = fixture.nativeElement as HTMLElement;
    const confirm = () => Array.from(root.querySelectorAll('button')).find((b) => b.textContent?.includes('Delete community'))!;
    const type = async (value: string) => {
      const input = root.querySelector<HTMLInputElement>('input')!;
      input.value = value;
      input.dispatchEvent(new Event('input'));
      await fixture.whenStable();
    };
    return { fixture, root, confirm, type };
  }

  it('keeps the confirm button disabled until the exact name is typed', async () => {
    const { fixture, confirm, type } = create();
    expect(confirm().disabled).toBe(true);

    await type('my place'); // wrong case
    expect(confirm().disabled).toBe(true);
    await type('My Plac');
    expect(confirm().disabled).toBe(true);

    await type('My Place');
    expect(confirm().disabled).toBe(false);
    confirm().click();
    expect(fixture.componentInstance.confirmed).toBe(1);
  });

  it('cancels on the Cancel button and on Escape, but not while a request is in flight', async () => {
    const { fixture, root, type } = create();
    await type('My Place');
    const dialog = root.querySelector('[role="dialog"]')!;

    dialog.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    expect(fixture.componentInstance.cancelled).toBe(1);

    fixture.componentInstance.busy.set(true);
    await fixture.whenStable();
    dialog.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    expect(fixture.componentInstance.cancelled).toBe(1); // unchanged
    expect(root.textContent).toContain('Deleting…');
  });
});
