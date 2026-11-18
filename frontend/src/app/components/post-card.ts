import { Component, computed, inject, input, output } from '@angular/core';
import { RouterLink } from '@angular/router';
import { FeedItem } from '../api/api-types';
import { AuthService } from '../core/auth.service';
import { MyCommunities } from '../core/my-communities';
import { PostStates } from '../core/post-states';
import { ItemMenu } from './item-menu';
import { TimeAgo } from './time-ago';

/**
 * One post in a list (community feed, Home, Popular): the score, the title, a preview, who and when, the comment count, a
 * Save / Saved button, and the "..." menu (Report for others, Delete for the author, Remove for a moderator). It only reports
 * the menu choices; the page owns the dialogs and the requests.
 */
@Component({
  selector: 'app-post-card',
  imports: [RouterLink, TimeAgo, ItemMenu],
  styleUrl: './post-card.css',
  template: `
    <li class="post-card" [attr.data-post-id]="item().id">
      <div class="post-card__score" title="Score (vote on the post page)">
        <span class="visually-hidden">Score: </span>{{ item().score }}
      </div>
      <div class="post-card__main">
        <h2 class="post-card__title"><a [routerLink]="['/posts', item().id]">{{ item().title }}</a></h2>
        <p class="post-card__preview">{{ preview() }}</p>
        <p class="post-card__meta">
          @if (showCommunity()) {
            <a [routerLink]="['/c', item().communitySlug]">c/{{ item().communitySlug }}</a> ·
          }
          u/{{ item().authorName }} · <app-time-ago [iso]="item().createdAt" /> ·
          <a [routerLink]="['/posts', item().id]">{{ item().commentCount }} {{ item().commentCount === 1 ? 'comment' : 'comments' }}</a>
          @if (saved() !== null) {
            ·
            <button class="link-button" type="button" data-testid="save-button" [attr.aria-pressed]="saved()"
                    [attr.aria-label]="(saved() ? 'Unsave ' : 'Save ') + item().title" (click)="saveToggled.emit()">
              {{ saved() ? 'Saved ✓' : 'Save' }}
            </button>
          }
          @if (auth.isLoggedIn()) {
            <app-item-menu label="post" [canDelete]="mine()" [canReport]="!mine()" [canRemove]="moderator()"
              (deleteRequested)="deleteRequested.emit()" (reportRequested)="reportRequested.emit()" (removeRequested)="removeRequested.emit()" />
          }
        </p>
      </div>
    </li>
  `,
})
export class PostCard {
  protected readonly auth = inject(AuthService);
  private readonly communities = inject(MyCommunities);
  private readonly states = inject(PostStates);

  readonly item = input.required<FeedItem>();
  /** Home and Popular list posts of many communities, so they name the community; a community page does not. */
  readonly showCommunity = input(false);

  readonly saveToggled = output<void>();
  readonly deleteRequested = output<void>();
  readonly reportRequested = output<void>();
  readonly removeRequested = output<void>();

  protected readonly saved = computed(() => this.states.isSaved(this.item().id));
  protected readonly mine = computed(() => this.auth.user()?.id === this.item().authorId);
  protected readonly moderator = computed(() => !this.mine() && this.communities.isLeader(this.item().communityId));
  protected readonly preview = computed(() => (this.item().bodyPreview.length >= 200 ? `${this.item().bodyPreview.trimEnd()}…` : this.item().bodyPreview));
}
