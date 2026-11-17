import { Component, ElementRef, inject, input, output, signal } from '@angular/core';

/**
 * A minimal "..." menu with one action, Delete. Shown only on the signed-in user's own posts and comments; the
 * server still checks (403) because the client only hides the option, it does not enforce anything.
 */
@Component({
  selector: 'app-item-menu',
  styleUrl: './item-menu.css',
  host: { '(document:click)': 'closeIfOutside($event)', '(keydown.escape)': 'open.set(false)' },
  template: `
    <button
      class="menu__trigger"
      type="button"
      aria-haspopup="menu"
      [attr.aria-expanded]="open()"
      [attr.aria-label]="'More actions for ' + label()"
      (click)="open.set(!open())"
    >
      <span aria-hidden="true">···</span>
    </button>
    @if (open()) {
      <div class="menu__list" role="menu">
        <button class="menu__item" type="button" role="menuitem" (click)="open.set(false); deleteRequested.emit()">Delete</button>
      </div>
    }
  `,
})
export class ItemMenu {
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  /** Names the item for screen readers: "post", "comment". */
  readonly label = input('post');
  readonly deleteRequested = output<void>();

  protected readonly open = signal(false);

  protected closeIfOutside(event: Event): void {
    if (this.open() && !this.host.nativeElement.contains(event.target as Node)) {
      this.open.set(false);
    }
  }
}
