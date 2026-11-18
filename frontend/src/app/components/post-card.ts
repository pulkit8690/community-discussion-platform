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
        <p class="post-card__meta">
          @if (showCommunity()) {
            <a class="post-card__community" [routerLink]="['/c', item().communitySlug]">c/{{ item().communitySlug }}</a>
          }
          <span>Posted by u/{{ item().authorName }}</span>
          <span class="post-card__dot" aria-hidden="true">·</span>
          <app-time-ago [iso]="item().createdAt" />
        </p>
        <h2 class="post-card__title"><a [routerLink]="['/posts', item().id]">{{ item().title }}</a></h2>
        <p class="post-card__preview">{{ preview() }}</p>
        <div class="post-card__actions">
          <a class="post-card__action" [routerLink]="['/posts', item().id]">
            <svg viewBox="0 0 20 20" width="16" height="16" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linejoin="round" aria-hidden="true" focusable="false"><path d="M3.5 4.5h13v9h-7l-3.5 3v-3H3.5z" /></svg>
            {{ item().commentCount }} {{ item().commentCount === 1 ? 'comment' : 'comments' }}
          </a>
          @if (saved() !== null) {
            <button class="link-button" type="button" data-testid="save-button" [attr.aria-pressed]="saved()"
                    [attr.aria-label]="(saved() ? 'Unsave ' : 'Save ') + item().title" (click)="saveToggled.emit()">
              <svg viewBox="0 0 20 20" width="16" height="16" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linejoin="round" aria-hidden="true" focusable="false"><path d="M5.5 3.5h9v13L10 13l-4.5 3.5z" [attr.fill]="saved() ? 'currentColor' : 'none'" /></svg>
              {{ saved() ? 'Saved ✓' : 'Save' }}
            </button>
          }
          @if (auth.isLoggedIn()) {
            <app-item-menu label="post" [canDelete]="mine()" [canReport]="!mine()" [canRemove]="moderator()"
              (deleteRequested)="deleteRequested.emit()" (reportRequested)="reportRequested.emit()" (removeRequested)="removeRequested.emit()" />
          }
        </div>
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
