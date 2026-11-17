import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, TestRequest, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { PostDetailResponse } from '../../api/api-types';
import { TOKEN_STORAGE_KEY } from '../../core/auth.service';
import { fakeJwt } from '../../core/testing';
import { ThreadPage } from './thread-page';
import { findVote, setVote } from './thread-state';

const THREAD: PostDetailResponse = {
  post: { id: 7, communityId: 1, authorId: 3, title: 'A post', body: 'Body <b>not bold</b>', score: 5, createdAt: '2026-06-01T12:00:00Z', myVote: 0 },
  comments: [
    {
      id: 11, postId: 7, authorId: 4, body: 'top level', score: 2, createdAt: '2026-06-01T12:05:00Z', myVote: 0,
      replies: [{ id: 12, postId: 7, parentId: 11, authorId: 5, body: 'a reply', score: 1, createdAt: '2026-06-01T12:06:00Z', myVote: 1 }],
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
