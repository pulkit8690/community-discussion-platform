import { Component, ElementRef, computed, inject, input, output, signal } from '@angular/core';

/**
 * A "..." menu on a post or comment. What it offers depends on who is looking: the author can Edit and Delete, anyone signed
 * in can Report someone else's item, and a moderator can Remove it. It only reports the choice; the page does the work. The
 * server checks every action again (403): the client only hides options, it enforces nothing.
 */
@Component({
  selector: 'app-item-menu',
  styleUrl: './item-menu.css',
  host: { '(document:click)': 'closeIfOutside($event)', '(keydown.escape)': 'open.set(false)' },
  template: `
    @if (any()) {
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
          @if (canEdit()) {
            <button class="menu__item" type="button" role="menuitem" (click)="open.set(false); editRequested.emit()">Edit</button>
          }
          @if (canReport()) {
            <button class="menu__item" type="button" role="menuitem" (click)="open.set(false); reportRequested.emit()">Report</button>
          }
          @if (canDelete()) {
            <button class="menu__item menu__item--danger" type="button" role="menuitem" (click)="open.set(false); deleteRequested.emit()">Delete</button>
          }
          @if (canRemove()) {
            <button class="menu__item menu__item--danger" type="button" role="menuitem" (click)="open.set(false); removeRequested.emit()">Remove (moderator)</button>
          }
        </div>
      }
    }
  `,
})
export class ItemMenu {
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  /** Names the item for screen readers: "post", "comment". */
  readonly label = input('post');
  /** Delete is on by default: the original use was "the author's own item". */
  readonly canDelete = input(true);
  readonly canEdit = input(false);
  readonly canReport = input(false);
  readonly canRemove = input(false);
  readonly deleteRequested = output<void>();
  readonly editRequested = output<void>();
  readonly reportRequested = output<void>();
  readonly removeRequested = output<void>();

  protected readonly open = signal(false);
  protected readonly any = computed(() => this.canDelete() || this.canEdit() || this.canReport() || this.canRemove());

  protected closeIfOutside(event: Event): void {
    if (this.open() && !this.host.nativeElement.contains(event.target as Node)) {
      this.open.set(false);
    }
  }
}
