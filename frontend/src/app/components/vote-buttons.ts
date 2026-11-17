import { Component, input, output } from '@angular/core';

/**
 * Up and down arrows around a score. It only reports clicks; deciding what a click means and talking to the server
 * is the page's job (see core/vote.ts). While `pending` both buttons are disabled so a target can never have two
 * votes in flight.
 */
@Component({
  selector: 'app-vote-buttons',
  styleUrl: './vote-buttons.css',
  template: `
    <div class="vote" [class.vote--horizontal]="horizontal()">
      <button
        class="vote__btn"
        type="button"
        [class.vote__btn--active]="myVote() === 1"
        [attr.aria-pressed]="myVote() === 1"
        [attr.aria-label]="'Upvote ' + label()"
        [disabled]="pending()"
        (click)="voted.emit(1)"
      >
        <svg viewBox="0 0 16 16" aria-hidden="true"><path d="M8 3 14 11H2z" /></svg>
      </button>
      <span class="vote__score" aria-live="polite"><span class="visually-hidden">Score: </span>{{ score() }}</span>
      <button
        class="vote__btn"
        type="button"
        [class.vote__btn--active-down]="myVote() === -1"
        [attr.aria-pressed]="myVote() === -1"
        [attr.aria-label]="'Downvote ' + label()"
        [disabled]="pending()"
        (click)="voted.emit(-1)"
      >
        <svg viewBox="0 0 16 16" aria-hidden="true"><path d="M8 13 2 5h12z" /></svg>
      </button>
    </div>
  `,
})
export class VoteButtons {
  readonly score = input.required<number>();
  /** 1, -1, 0 or undefined (anonymous): only 1 and -1 highlight a button. */
  readonly myVote = input<number | undefined>(undefined);
  readonly pending = input(false);
  /** Names the target for screen readers: "post", "comment by u/3". */
  readonly label = input('post');
  readonly horizontal = input(false);
  readonly voted = output<1 | -1>();
}
