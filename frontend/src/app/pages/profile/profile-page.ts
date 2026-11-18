import { HttpErrorResponse } from '@angular/common/http';
import { DatePipe } from '@angular/common';
import { Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { ProfileApi } from '../../api/profile-api';
import { TimeAgo } from '../../components/time-ago';
import { AuthService } from '../../core/auth.service';
import { describeError } from '../../core/problem';

type Tab = 'posts' | 'comments';

/**
 * /u/:username: karma (computed on read by the server, public content only) and two tabs, Posts and Comments, each paged (20)
 * and filtered for the viewer by the server: a member of a private community sees that user's posts there, nobody else does.
 * An unknown username is a clear "no such user" state, not a blank page.
 */
@Component({
  selector: 'app-profile-page',
  imports: [RouterLink, TimeAgo, DatePipe],
  styleUrl: './profile-page.css',
  template: `
    @if (notFound()) {
      <div data-testid="user-not-found">
        <h1>No such user</h1>
        <p class="muted">There is no account called <strong>u/{{ username() }}</strong>.</p>
        <p><a routerLink="/popular">Back to Popular</a></p>
      </div>
    } @else if (profile.error()) {
      <div class="alert" role="alert"><p>{{ errorText() }}</p></div>
      <button class="btn btn--quiet" type="button" (click)="profile.reload()">Try again</button>
    } @else if (profile.hasValue()) {
      @let p = profile.value();
      <header class="profile-header">
        <h1>u/{{ p.username }}</h1>
        <p class="muted">Joined {{ p.createdAt | date: 'mediumDate' }}@if (isMe()) { · this is you }</p>
        <dl class="karma" data-testid="karma">
          <div><dt>Karma</dt><dd data-testid="total-karma">{{ p.totalKarma }}</dd></div>
          <div><dt>Post karma</dt><dd>{{ p.postKarma }}</dd></div>
          <div><dt>Comment karma</dt><dd>{{ p.commentKarma }}</dd></div>
        </dl>
        <p class="muted karma-note">Karma counts live posts and comments in public communities only.</p>
      </header>

      <div class="tabs" role="tablist" aria-label="Activity">
        <button role="tab" type="button" id="tab-posts" [attr.aria-selected]="tab() === 'posts'" (click)="select('posts')">Posts</button>
        <button role="tab" type="button" id="tab-comments" [attr.aria-selected]="tab() === 'comments'" (click)="select('comments')">Comments</button>
      </div>

      <div role="tabpanel" [attr.aria-labelledby]="'tab-' + tab()">
        @if (tab() === 'posts') {
          @if (posts.error()) {
            <div class="alert" role="alert"><p>{{ describe(posts.error()) }}</p></div>
            <button class="btn btn--quiet" type="button" (click)="posts.reload()">Try again</button>
          } @else if (posts.hasValue()) {
            @let list = posts.value();
            @if (list.items.length === 0) {
              <div class="empty" data-testid="no-posts"><p>No posts to show{{ pageNumber() > 0 ? ' on this page' : '' }}.</p></div>
            } @else {
              <ol class="feed" data-testid="user-posts">
                @for (item of list.items; track item.id) {
                  <li class="post-card">
                    <div class="post-card__score"><span class="visually-hidden">Score: </span>{{ item.score }}</div>
                    <div class="post-card__main">
                      <h2 class="post-card__title"><a [routerLink]="['/posts', item.id]">{{ item.title }}</a></h2>
                      @if (item.bodyPreview) { <p class="post-card__preview">{{ item.bodyPreview }}</p> }
                      <p class="post-card__meta">
                        <a [routerLink]="['/c', item.communitySlug]">c/{{ item.communitySlug }}</a> · <app-time-ago [iso]="item.createdAt" /> ·
                        {{ item.commentCount }} {{ item.commentCount === 1 ? 'comment' : 'comments' }}
                      </p>
                    </div>
                  </li>
                }
              </ol>
            }
          } @else {
            <p class="muted" role="status">Loading posts…</p>
          }
        } @else {
          @if (comments.error()) {
            <div class="alert" role="alert"><p>{{ describe(comments.error()) }}</p></div>
            <button class="btn btn--quiet" type="button" (click)="comments.reload()">Try again</button>
          } @else if (comments.hasValue()) {
            @let list = comments.value();
            @if (list.items.length === 0) {
              <div class="empty" data-testid="no-comments"><p>No comments to show{{ pageNumber() > 0 ? ' on this page' : '' }}.</p></div>
            } @else {
              <ol class="feed" data-testid="user-comments">
                @for (item of list.items; track item.id) {
                  <li class="post-card">
                    <div class="post-card__score"><span class="visually-hidden">Score: </span>{{ item.score }}</div>
                    <div class="post-card__main">
                      <p class="post-card__preview">{{ item.preview }}</p>
                      <p class="post-card__meta">
                        on <a [routerLink]="['/posts', item.postId]">{{ item.postTitle }}</a> in
                        <a [routerLink]="['/c', item.communitySlug]">c/{{ item.communitySlug }}</a> · <app-time-ago [iso]="item.createdAt" />
                      </p>
                    </div>
                  </li>
                }
              </ol>
            }
          } @else {
            <p class="muted" role="status">Loading comments…</p>
          }
        }
        @if (hasPager()) {
          <nav class="pager" aria-label="Pages">
            <button class="btn btn--quiet" type="button" [disabled]="pageNumber() === 0" (click)="go(pageNumber() - 1)">Previous</button>
            <span class="muted">Page {{ pageNumber() + 1 }}</span>
            <button class="btn btn--quiet" type="button" [disabled]="!hasNext()" (click)="go(pageNumber() + 1)">Next</button>
          </nav>
        }
      </div>
    } @else {
      <p class="muted" role="status" data-testid="profile-loading">Loading the profile…</p>
    }
  `,
})
export class ProfilePage {
  private readonly api = inject(ProfileApi);
  private readonly auth = inject(AuthService);

  readonly username = input.required<string>();

  protected readonly tab = signal<Tab>('posts');
  protected readonly pageNumber = signal(0);

  protected readonly profile = rxResource({
    params: () => ({ username: this.username() }),
    stream: ({ params }) => this.api.profile(params.username),
  });
  /** Only the open tab is requested; switching tabs or pages issues the next request. */
  protected readonly posts = rxResource({
    params: () => (this.tab() === 'posts' && this.profile.hasValue() ? { u: this.username(), page: this.pageNumber() } : undefined),
    stream: ({ params }) => this.api.posts(params.u, params.page),
  });
  protected readonly comments = rxResource({
    params: () => (this.tab() === 'comments' && this.profile.hasValue() ? { u: this.username(), page: this.pageNumber() } : undefined),
    stream: ({ params }) => this.api.comments(params.u, params.page),
  });

  protected readonly notFound = computed(() => {
    const e = this.profile.error();
    return e instanceof HttpErrorResponse && e.status === 404;
  });
  protected readonly errorText = computed(() => {
    const e = this.profile.error();
    return e === undefined ? '' : describeError(e).summary;
  });
  protected readonly isMe = computed(() => this.auth.user()?.username?.toLowerCase() === this.username().toLowerCase());

  protected readonly hasNext = computed(() => {
    const list = this.tab() === 'posts' ? (this.posts.hasValue() ? this.posts.value() : null) : this.comments.hasValue() ? this.comments.value() : null;
    return list?.hasNext ?? false;
  });
  protected readonly hasPager = computed(() => this.pageNumber() > 0 || this.hasNext());

  constructor() {
    // moving from one profile to another reuses this component: start again on the Posts tab, first page
    effect(() => {
      this.username();
      untracked(() => {
        this.tab.set('posts');
        this.pageNumber.set(0);
      });
    });
  }

  protected describe(e: unknown): string {
    return describeError(e).summary;
  }

  protected select(tab: Tab): void {
    this.tab.set(tab);
    this.pageNumber.set(0);
  }

  protected go(page: number): void {
    this.pageNumber.set(Math.max(0, page));
  }
}
