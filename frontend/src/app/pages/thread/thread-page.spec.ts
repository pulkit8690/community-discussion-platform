import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, TestRequest, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { vi } from 'vitest';
import { PostDetailResponse } from '../../api/api-types';
import { AuthService, TOKEN_STORAGE_KEY } from '../../core/auth.service';
import { fakeJwt } from '../../core/testing';
import { ThreadPage } from './thread-page';
import { findVote, setVote } from './thread-state';

const THREAD: PostDetailResponse = {
  post: { id: 7, communityId: 1, authorId: 3, authorName: 'alice', title: 'A post', body: 'Body <b>not bold</b>', score: 5, createdAt: '2026-06-01T12:00:00Z', deleted: false, myVote: 0 },
  comments: [
    {
      id: 11, postId: 7, authorId: 4, authorName: 'bob', body: 'top level', score: 2, createdAt: '2026-06-01T12:05:00Z', deleted: false, myVote: 0,
      replies: [{ id: 12, postId: 7, parentId: 11, authorId: 5, authorName: 'carol', body: 'a reply', score: 1, createdAt: '2026-06-01T12:06:00Z', deleted: false, myVote: 1 }],
    },
  ],
};

describe('ThreadPage voting', () => {
  let http: HttpTestingController;
  let fixture: ComponentFixture<ThreadPage>;
  let root: HTMLElement;

  beforeEach(async () => {
    localStorage.clear();
    localStorage.setItem(TOKEN_STORAGE_KEY, fakeJwt(Math.floor(Date.now() / 1000) + 3600));
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])] });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(ThreadPage);
    fixture.componentRef.setInput('id', '7');
    fixture.detectChanges();
    http.expectOne('/api/posts/7').flush(structuredClone(THREAD));
    await fixture.whenStable();
    root = fixture.nativeElement as HTMLElement;
  });

  afterEach(() => localStorage.clear());

  const upvote = () => root.querySelector<HTMLButtonElement>('button[aria-label="Upvote post"]')!;
  const postScore = () => Number(/-?\d+/.exec(root.querySelector('.post .vote__score')!.textContent ?? '')![0]);

  it('updates the score at once, and rolls back with an error when the request fails', async () => {
    expect(postScore()).toBe(5);
    expect(upvote().getAttribute('aria-pressed')).toBe('false');

    upvote().click();
    await fixture.whenStable();
    // optimistic: before any response
    expect(postScore()).toBe(6);
    expect(upvote().getAttribute('aria-pressed')).toBe('true');
    expect(upvote().disabled).toBe(true); // one request in flight per target
    const request: TestRequest = http.expectOne('/api/posts/7/vote');
    expect(request.request.method).toBe('PUT');
    expect(request.request.body).toEqual({ value: 1 }); // a number, never a string

    request.flush({ title: 'Internal server error' }, { status: 500, statusText: 'Server Error' });
    await fixture.whenStable();

    expect(postScore()).toBe(5); // exactly what was there before
    expect(upvote().getAttribute('aria-pressed')).toBe('false');
    expect(upvote().disabled).toBe(false);
    expect(root.querySelector('[role="alert"]')?.textContent).toContain('Your vote was not saved');
  });

  it('reconciles with the server response, toggles off on a second click, and only top-level comments have Reply', async () => {
    upvote().click();
    await fixture.whenStable();
    http.expectOne('/api/posts/7/vote').flush({ score: 9, myVote: 1 }); // others voted meanwhile: the server wins
    await fixture.whenStable();
    expect(postScore()).toBe(9);
    expect(upvote().getAttribute('aria-pressed')).toBe('true');

    upvote().click(); // clicking the active direction sends 0
    await fixture.whenStable();
    const toggle = http.expectOne('/api/posts/7/vote');
    expect(toggle.request.body).toEqual({ value: 0 });
    toggle.flush({ score: 8, myVote: 0 });
    await fixture.whenStable();
    expect(postScore()).toBe(8);
    expect(upvote().getAttribute('aria-pressed')).toBe('false');

    const replyButtons = Array.from(root.querySelectorAll('button')).filter((b) => b.textContent?.trim() === 'Reply');
    expect(replyButtons).toHaveLength(1); // one top-level comment; its reply has no Reply button
    expect(root.querySelector('.body')?.innerHTML).not.toContain('<b>'); // user text is escaped, never HTML
  });
});

/** A deleted post with a deleted comment that still has a live reply. */
const DELETED_THREAD: PostDetailResponse = {
  post: { id: 7, communityId: 1, authorId: null, authorName: null, title: 'Kept title', body: null, score: 5, createdAt: '2026-06-01T12:00:00Z', deleted: true },
  comments: [
    {
      id: 11, postId: 7, authorId: null, authorName: null, body: null, score: 2, createdAt: '2026-06-01T12:05:00Z', deleted: true,
      replies: [{ id: 12, postId: 7, parentId: 11, authorId: 5, authorName: 'carol', body: 'still here', score: 1, createdAt: '2026-06-01T12:06:00Z', deleted: false }],
    },
  ],
};

function openThread(thread: PostDetailResponse, userId: number | null): { fixture: ComponentFixture<ThreadPage>; http: HttpTestingController; root: HTMLElement } {
  localStorage.clear();
  localStorage.setItem(TOKEN_STORAGE_KEY, fakeJwt(Math.floor(Date.now() / 1000) + 3600));
  TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])] });
  if (userId !== null) {
    TestBed.inject(AuthService).user.set({ id: userId, email: 'x@example.com', username: 'me', createdAt: '2026-01-01T00:00:00Z' });
  }
  const http = TestBed.inject(HttpTestingController);
  const fixture = TestBed.createComponent(ThreadPage);
  fixture.componentRef.setInput('id', '7');
  fixture.detectChanges();
  http.expectOne('/api/posts/7').flush(structuredClone(thread));
  return { fixture, http, root: fixture.nativeElement as HTMLElement };
}

const text = (root: HTMLElement, id: string) => Array.from(root.querySelectorAll(`[data-testid="${id}"]`)).map((e) => e.textContent?.trim());

describe('ThreadPage deleted items', () => {
  afterEach(() => localStorage.clear());

  it('shows [deleted] for the body and author, keeps the title and live replies, and offers no vote or reply on deleted items', async () => {
    const { fixture, root } = openThread(DELETED_THREAD, 3);
    await fixture.whenStable();

    expect(root.querySelector('h1')?.textContent).toBe('Kept title');
    expect(text(root, 'post-body')).toEqual(['[deleted]']);
    expect(text(root, 'post-author')).toEqual(['[deleted]']);
    expect(root.querySelector('[data-testid="post-author"]')?.tagName).toBe('SPAN'); // muted text, not a link
    expect(root.querySelector('[data-testid="post-author"]')?.classList).toContain('deleted');
    // the deleted comment, then its live reply
    expect(text(root, 'comment-body')).toEqual(['[deleted]', 'still here']);
    expect(text(root, 'comment-author')).toEqual(['[deleted]', 'u/carol']);
    // no vote buttons anywhere (the thread is closed, the server answers 409 to them); no Reply button; no comment box
    expect(root.querySelectorAll('app-vote-buttons')).toHaveLength(0);
    expect(root.querySelector('button[aria-label^="Upvote post"]')).toBeNull();
    expect(Array.from(root.querySelectorAll('button')).some((b) => b.textContent?.trim() === 'Reply')).toBe(false);
    expect(root.querySelector('app-comment-form')).toBeNull();
    // no menu on the deleted post or the deleted comment: the only one is Report on the live reply
    expect(root.querySelectorAll('app-item-menu')).toHaveLength(1);
    expect(root.querySelector('button[aria-label="More actions for reply"]')).not.toBeNull();
  });

  it('shows u/username for a live post, comment and reply', async () => {
    const { fixture, root } = openThread(THREAD, null);
    await fixture.whenStable();
    expect(text(root, 'post-author')).toEqual(['u/alice']);
    expect(text(root, 'comment-author')).toEqual(['u/bob', 'u/carol']);
  });
});

describe('ThreadPage delete flow', () => {
  afterEach(() => localStorage.clear());

  const menuOf = (root: HTMLElement, label: string) => root.querySelector<HTMLButtonElement>(`button[aria-label="More actions for ${label}"]`);
  const choose = async (fixture: ComponentFixture<ThreadPage>, trigger: HTMLButtonElement) => {
    trigger.click();
    await fixture.whenStable();
    Array.from(fixture.nativeElement.querySelectorAll('[role="menuitem"]') as NodeListOf<HTMLButtonElement>).find((b) => b.textContent?.trim() === 'Delete')!.click();
    await fixture.whenStable();
  };
  const dialog = (root: HTMLElement) => root.querySelector('[role="dialog"]');
  const button = (root: HTMLElement, name: string) => Array.from(root.querySelectorAll('button')).find((b) => b.textContent?.trim() === name)!;

  const itemsOf = async (fixture: ComponentFixture<ThreadPage>, trigger: HTMLButtonElement) => {
    trigger.click();
    await fixture.whenStable();
    const labels = Array.from(fixture.nativeElement.querySelectorAll('[role="menuitem"]') as NodeListOf<HTMLElement>).map((b) => b.textContent?.trim());
    trigger.click(); // close again
    await fixture.whenStable();
    return labels;
  };

  it('offers Edit and Delete on your own items and only Report on everybody else', async () => {
    const { fixture, root } = openThread(THREAD, 4); // bob wrote the top-level comment
    await fixture.whenStable();
    expect(await itemsOf(fixture, menuOf(root, 'comment')!)).toEqual(['Edit', 'Delete']);
    expect(await itemsOf(fixture, menuOf(root, 'post')!)).toEqual(['Report']);
    expect(await itemsOf(fixture, menuOf(root, 'reply')!)).toEqual(['Report']);
  });

  it('a visitor gets no menu at all', async () => {
    localStorage.clear();
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])] });
    const http = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(ThreadPage);
    fixture.componentRef.setInput('id', '7');
    fixture.detectChanges();
    http.expectOne('/api/posts/7').flush(structuredClone(THREAD));
    await fixture.whenStable();
    expect(fixture.nativeElement.querySelectorAll('app-item-menu')).toHaveLength(0);
  });

  it('asks first: cancel sends nothing; confirm deletes the comment and re-fetches the thread', async () => {
    const { fixture, http, root } = openThread(THREAD, 4);
    await fixture.whenStable();

    await choose(fixture, menuOf(root, 'comment')!);
    expect(dialog(root)?.textContent).toContain('Delete this comment?');
    button(root, 'Cancel').click();
    await fixture.whenStable();
    expect(dialog(root)).toBeNull();
    http.expectNone('/api/comments/11');

    await choose(fixture, menuOf(root, 'comment')!);
    button(root, 'Delete').click();
    await fixture.whenStable();
    const request = http.expectOne('/api/comments/11');
    expect(request.request.method).toBe('DELETE');
    expect(button(root, 'Deleting…').disabled).toBe(true); // one request at a time
    request.flush(null, { status: 204, statusText: 'No Content' });
    fixture.detectChanges();
    await new Promise((resolve) => setTimeout(resolve)); // not whenStable(): the re-fetch below keeps the app busy

    expect(dialog(root)).toBeNull();
    const refetch = http.expectOne('/api/posts/7');
    expect(root.querySelector('.comment-list')).not.toBeNull(); // the old thread stays on screen while it loads
    refetch.flush(structuredClone(THREAD));
  });

  it('shows the server message and keeps the dialog open on a 403', async () => {
    const { fixture, http, root } = openThread(THREAD, 4);
    await fixture.whenStable();
    await choose(fixture, menuOf(root, 'comment')!);
    button(root, 'Delete').click();
    await fixture.whenStable();

    http.expectOne('/api/comments/11').flush(
      { title: 'Forbidden', status: 403, detail: 'Only the author can delete this.' },
      { status: 403, statusText: 'Forbidden' },
    );
    await fixture.whenStable();

    expect(dialog(root)?.querySelector('[role="alert"]')?.textContent).toContain('Only the author can delete this.');
    expect(button(root, 'Delete').disabled).toBe(false);
  });

  it('after deleting the post, goes to the feed of its community', async () => {
    const { fixture, http, root } = openThread(THREAD, 3); // alice wrote the post
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    await fixture.whenStable();

    await choose(fixture, menuOf(root, 'post')!);
    button(root, 'Delete').click();
    await fixture.whenStable();
    http.expectOne('/api/posts/7').flush(null, { status: 204, statusText: 'No Content' });
    await fixture.whenStable();
    http.expectOne('/api/communities').flush([{ id: 1, slug: 'java', name: 'Java', description: null, createdAt: '', ownerId: null, ownerName: null }]);

    expect(navigate).toHaveBeenCalledWith(['/c', 'java']);
  });
});

describe('thread-state helpers', () => {
  it('find and set work on the post, a comment and a reply, without mutating the original', () => {
    expect(findVote(THREAD, { kind: 'post', id: 7 })).toEqual({ score: 5, myVote: 0 });
    expect(findVote(THREAD, { kind: 'comment', id: 12 })).toEqual({ score: 1, myVote: 1 }); // a reply
    expect(findVote(THREAD, { kind: 'comment', id: 999 })).toBeNull();

    const next = setVote(THREAD, { kind: 'comment', id: 12 }, 0, 0);
    expect(findVote(next, { kind: 'comment', id: 12 })).toEqual({ score: 0, myVote: 0 });
    expect(findVote(next, { kind: 'comment', id: 11 })).toEqual({ score: 2, myVote: 0 });
    expect(findVote(THREAD, { kind: 'comment', id: 12 })).toEqual({ score: 1, myVote: 1 }); // original untouched
  });
});
