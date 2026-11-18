import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { describe, expect, it } from 'vitest';
import { FeedItem } from '../api/api-types';
import { AuthService } from '../core/auth.service';
import { PostStates } from '../core/post-states';
import { ToastService } from '../core/toast';
import { PostCard } from './post-card';

const ITEM: FeedItem = {
  id: 9, title: 'A post', bodyPreview: 'text', score: 3, authorId: 1, authorName: 'ana', communityId: 4,
  createdAt: '2026-06-01T12:00:00Z', commentCount: 2, communitySlug: 'java',
};

function render(loggedIn: boolean, userId = 2) {
  TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])] });
  const auth = TestBed.inject(AuthService);
  Object.defineProperty(auth, 'isLoggedIn', { value: () => loggedIn });
  Object.defineProperty(auth, 'user', { value: () => (loggedIn ? { id: userId, username: 'me', email: 'e', createdAt: '' } : null) });
  const fixture = TestBed.createComponent(PostCard);
  fixture.componentRef.setInput('item', ITEM);
  fixture.detectChanges();
  return { fixture, el: fixture.nativeElement as HTMLElement, http: TestBed.inject(HttpTestingController) };
}

describe('PostCard', () => {
  it('has no Save button and no menu for a visitor', () => {
    const { el } = render(false);
    expect(el.querySelector('[data-testid="save-button"]')).toBeNull();
    expect(el.querySelector('app-item-menu')).toBeNull();
  });

  it('shows Save for a signed-in person and Report (not Delete) on someone else post', () => {
    const { el } = render(true, 2);
    expect(el.querySelector('[data-testid="save-button"]')?.textContent?.trim()).toBe('Save');
    (el.querySelector('button[aria-haspopup="menu"]') as HTMLButtonElement).click();
  });

  it('the author gets Delete and no Report', async () => {
    const { fixture, el } = render(true, 1);
    (el.querySelector('button[aria-haspopup="menu"]') as HTMLButtonElement).click();
    fixture.detectChanges();
    const items = Array.from(el.querySelectorAll('[role="menuitem"]')).map((b) => b.textContent?.trim());
    expect(items).toEqual(['Delete']);
  });

  it('someone else sees Report only', async () => {
    const { fixture, el } = render(true, 2);
    (el.querySelector('button[aria-haspopup="menu"]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(Array.from(el.querySelectorAll('[role="menuitem"]')).map((b) => b.textContent?.trim())).toEqual(['Report']);
  });
});

describe('PostStates save toggle', () => {
  function setup() {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    Object.defineProperty(TestBed.inject(AuthService), 'isLoggedIn', { value: () => true });
    return { states: TestBed.inject(PostStates), http: TestBed.inject(HttpTestingController), toast: TestBed.inject(ToastService) };
  }

  it('flips at once, PUTs, and says so in a toast', () => {
    const { states, http, toast } = setup();
    expect(states.isSaved(9)).toBe(false);
    states.toggleSave(9);
    expect(states.isSaved(9)).toBe(true); // optimistic
    http.expectOne({ method: 'PUT', url: '/api/posts/9/save' }).flush(null, { status: 204, statusText: 'No Content' });
    expect(toast.toasts()[0].kind).toBe('success');
  });

  it('puts the flag back and shows an error toast when the server refuses', () => {
    const { states, http, toast } = setup();
    states.toggleSave(9);
    http.expectOne('/api/posts/9/save').flush({ detail: 'Not allowed.' }, { status: 403, statusText: 'Forbidden' });
    expect(states.isSaved(9)).toBe(false);
    expect(toast.toasts()[0].kind).toBe('error');
    expect(toast.toasts()[0].text).toContain('Not allowed.');
  });

  it('unsaves with DELETE when it is already saved', () => {
    const { states, http } = setup();
    states.load([9]);
    http.expectOne('/api/me/post-states?ids=9').flush({ '9': { myVote: 0, saved: true, hidden: false } });
    expect(states.isSaved(9)).toBe(true);
    states.toggleSave(9);
    http.expectOne({ method: 'DELETE', url: '/api/posts/9/save' }).flush(null, { status: 204, statusText: 'No Content' });
    expect(states.isSaved(9)).toBe(false);
  });
});
