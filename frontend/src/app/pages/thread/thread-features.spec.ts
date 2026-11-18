import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { afterEach, describe, expect, it } from 'vitest';
import { PostDetailResponse } from '../../api/api-types';
import { AuthService, TOKEN_STORAGE_KEY } from '../../core/auth.service';
import { fakeJwt } from '../../core/testing';
import { ThreadPage } from './thread-page';

const THREAD: PostDetailResponse = {
  post: { id: 7, communityId: 1, authorId: 3, authorName: 'alice', title: 'A post', body: 'Body text', score: 5, createdAt: '2026-06-01T12:00:00Z', deleted: false, myVote: 0, editedAt: '2026-06-02T12:00:00Z' },
  comments: [
    {
      id: 11, postId: 7, authorId: 4, authorName: 'bob', body: 'top level', score: 2, createdAt: '2026-06-01T12:05:00Z', deleted: false, myVote: 0,
      replies: [
        { id: 12, postId: 7, parentId: 11, authorId: 5, authorName: 'carol', body: 'a reply', score: 1, createdAt: '2026-06-01T12:06:00Z', deleted: false, myVote: 0 },
        { id: 13, postId: 7, parentId: 11, authorId: null, authorName: null, body: null, score: 0, createdAt: '2026-06-01T12:07:00Z', deleted: false, removed: true },
      ],
    },
  ],
};

async function settle(fixture: { detectChanges(): void }): Promise<void> {
  await new Promise((resolve) => setTimeout(resolve, 0));
  fixture.detectChanges();
}

function open(userId: number | null, commentSort?: string) {
  localStorage.clear();
  if (userId !== null) {
    localStorage.setItem(TOKEN_STORAGE_KEY, fakeJwt(Math.floor(Date.now() / 1000) + 3600));
  }
  TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])] });
  if (userId !== null) {
    TestBed.inject(AuthService).user.set({ id: userId, email: 'x@example.com', username: 'me', createdAt: '2026-01-01T00:00:00Z' });
  }
  const http = TestBed.inject(HttpTestingController);
  const fixture: ComponentFixture<ThreadPage> = TestBed.createComponent(ThreadPage);
  fixture.componentRef.setInput('id', '7');
  if (commentSort) {
    fixture.componentRef.setInput('commentSort', commentSort);
  }
  fixture.detectChanges();
  return { fixture, http, root: fixture.nativeElement as HTMLElement };
}

describe('ThreadPage features', () => {
  afterEach(() => localStorage.clear());

  it('requests the plain thread for the default sort and ?commentSort= for another one', async () => {
    const a = open(null);
    a.http.expectOne('/api/posts/7').flush(structuredClone(THREAD));
    TestBed.resetTestingModule();
    const b = open(null, 'top');
    b.http.expectOne('/api/posts/7?commentSort=top').flush(structuredClone(THREAD));
    await settle(b.fixture);
    const select = b.root.querySelector<HTMLSelectElement>('[data-testid="comment-sort"]')!;
    expect(select.value).toBe('top');
  });

  it('an unknown ?commentSort= falls back to best', async () => {
    const { http } = open(null, 'nonsense');
    http.expectOne('/api/posts/7').flush(structuredClone(THREAD));
  });

  it('collapses and expands a comment: the replies are hidden and counted', async () => {
    const { fixture, http, root } = open(null);
    http.expectOne('/api/posts/7').flush(structuredClone(THREAD));
    await settle(fixture);
    expect(root.querySelectorAll('.comment')).toHaveLength(3);
    root.querySelector<HTMLButtonElement>('[data-testid="collapse"]')!.click();
    await settle(fixture);
    expect(root.querySelectorAll('.comment--reply')).toHaveLength(0);
    expect(root.querySelector('[data-testid="hidden-note"]')?.textContent).toContain('2 replies hidden');
    expect(root.querySelector('[data-testid="collapse"]')?.getAttribute('aria-expanded')).toBe('false');
    root.querySelector<HTMLButtonElement>('[data-testid="collapse"]')!.click();
    await settle(fixture);
    expect(root.querySelectorAll('.comment--reply')).toHaveLength(2);
  });

  it('shows [removed] with its own style, differently from [deleted], and keeps the live neighbour', async () => {
    const { fixture, http, root } = open(null);
    http.expectOne('/api/posts/7').flush(structuredClone(THREAD));
    await settle(fixture);
    const removed = Array.from(root.querySelectorAll('[data-testid="comment-body"]')).find((e) => e.textContent?.trim() === '[removed]')!;
    expect(removed.classList).toContain('removed');
    expect(removed.classList).not.toContain('deleted');
    expect(Array.from(root.querySelectorAll('[data-testid="comment-author"]')).map((e) => e.textContent?.trim())).toEqual(['u/bob', 'u/carol', '[removed]']);
    expect(root.textContent).toContain('a reply');
  });

  it('marks an edited post', async () => {
    const { fixture, http, root } = open(null);
    http.expectOne('/api/posts/7').flush(structuredClone(THREAD));
    await settle(fixture);
    expect(root.querySelector('.post [data-testid="edited-label"]')?.textContent?.trim()).toBe('edited');
  });

  it('edits your own comment inline: PUT the new text, then re-fetch', async () => {
    const { fixture, http, root } = open(4);
    http.expectOne('/api/posts/7').flush(structuredClone(THREAD));
    await settle(fixture);
    root.querySelector<HTMLButtonElement>('button[aria-label="More actions for comment"]')!.click();
    await settle(fixture);
    Array.from(root.querySelectorAll<HTMLButtonElement>('[role="menuitem"]')).find((b) => b.textContent?.trim() === 'Edit')!.click();
    await settle(fixture);
    const area = root.querySelector<HTMLTextAreaElement>('#edit-11')!;
    expect(area.value).toBe('top level');
    area.value = 'top level, corrected';
    area.dispatchEvent(new Event('input'));
    Array.from(root.querySelectorAll<HTMLButtonElement>('.edit-form button')).find((b) => b.textContent?.trim() === 'Save')!.click();
    const put = http.expectOne({ method: 'PUT', url: '/api/comments/11' });
    expect(put.request.body).toEqual({ body: 'top level, corrected' });
    put.flush({ ...THREAD.comments[0], body: 'top level, corrected', editedAt: '2026-06-03T00:00:00Z' });
    await settle(fixture);
    http.expectOne('/api/posts/7').flush(structuredClone(THREAD));
    await settle(fixture);
    expect(root.querySelector('#edit-11')).toBeNull();
  });

  it('shows the server sentence and keeps the editor open when the edit is refused', async () => {
    const { fixture, http, root } = open(4);
    http.expectOne('/api/posts/7').flush(structuredClone(THREAD));
    await settle(fixture);
    root.querySelector<HTMLButtonElement>('button[aria-label="More actions for comment"]')!.click();
    await settle(fixture);
    Array.from(root.querySelectorAll<HTMLButtonElement>('[role="menuitem"]')).find((b) => b.textContent?.trim() === 'Edit')!.click();
    await settle(fixture);
    Array.from(root.querySelectorAll<HTMLButtonElement>('.edit-form button')).find((b) => b.textContent?.trim() === 'Save')!.click();
    http.expectOne('/api/comments/11').flush({ detail: 'Only the author can edit this.' }, { status: 403, statusText: 'Forbidden' });
    await settle(fixture);
    expect(root.querySelector('.edit-form [role="alert"]')?.textContent).toContain('Only the author can edit this.');
  });

  it('Save on the post PUTs the save and flips the label; the comment Save works too', async () => {
    const { fixture, http, root } = open(9);
    http.expectOne('/api/posts/7').flush(structuredClone(THREAD));
    await settle(fixture);
    http.match((r) => r.url.startsWith('/api/me/post-states')).forEach((r) => r.flush({ '7': { myVote: 0, saved: false, hidden: false } }));
    await settle(fixture);
    root.querySelector<HTMLButtonElement>('[data-testid="save-post"]')!.click();
    http.expectOne({ method: 'PUT', url: '/api/posts/7/save' }).flush(null, { status: 204, statusText: 'No Content' });
    await settle(fixture);
    expect(root.querySelector('[data-testid="save-post"]')?.textContent?.trim()).toBe('Saved ✓');
    root.querySelector<HTMLButtonElement>('[data-testid="save-comment"]')!.click();
    http.expectOne({ method: 'PUT', url: '/api/comments/11/save' }).flush(null, { status: 204, statusText: 'No Content' });
    await settle(fixture);
    expect(root.querySelector('[data-testid="save-comment"]')?.textContent?.trim()).toBe('Saved ✓');
  });

  it('Report opens the report dialog and POSTs the reason', async () => {
    const { fixture, http, root } = open(9);
    http.expectOne('/api/posts/7').flush(structuredClone(THREAD));
    await settle(fixture);
    root.querySelector<HTMLButtonElement>('button[aria-label="More actions for comment"]')!.click();
    await settle(fixture);
    Array.from(root.querySelectorAll<HTMLButtonElement>('[role="menuitem"]')).find((b) => b.textContent?.trim() === 'Report')!.click();
    await settle(fixture);
    expect(root.querySelector('[role="dialog"]')?.textContent).toContain('Report this comment');
    Array.from(root.querySelectorAll<HTMLButtonElement>('[role="dialog"] button')).find((b) => b.textContent?.trim() === 'Send report')!.click();
    const request = http.expectOne({ method: 'POST', url: '/api/comments/11/report' });
    expect(request.request.body).toMatchObject({ reason: 'SPAM' });
    request.flush({ id: 1 });
    await settle(fixture);
    expect(root.querySelector('[role="dialog"]')).toBeNull();
  });
});
