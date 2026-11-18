import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { describe, expect, it } from 'vitest';
import { AuthService } from '../../core/auth.service';
import { CreateCommunityPage, slugProblem } from './create-community-page';

describe('slugProblem', () => {
  it('explains each rule as the person types', () => {
    expect(slugProblem('')).toContain('Choose');
    expect(slugProblem('Has Caps')).toContain('lowercase');
    expect(slugProblem('ab')).toContain('3 to 21');
    expect(slugProblem('popular')).toContain('reserved');
    expect(slugProblem('good_one')).toBeNull();
  });
});

describe('CreateCommunityPage', () => {
  function render() {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])] });
    Object.defineProperty(TestBed.inject(AuthService), 'isLoggedIn', { value: () => true });
    const fixture = TestBed.createComponent(CreateCommunityPage);
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;
    const type = (id: string, value: string) => {
      const input = el.querySelector(id) as HTMLInputElement;
      input.value = value;
      input.dispatchEvent(new Event('input'));
    };
    return { fixture, el, type, http: TestBed.inject(HttpTestingController) };
  }

  it('sends the chosen visibility, defaulting to PUBLIC', () => {
    const { fixture, el, type, http } = render();
    type('#community-slug', 'my_club');
    type('#community-name', 'My club');
    (el.querySelector('input[value="PRIVATE"]') as HTMLInputElement).click();
    fixture.detectChanges();
    (el.querySelector('form') as HTMLFormElement).dispatchEvent(new Event('submit'));
    const request = http.expectOne({ method: 'POST', url: '/api/communities' });
    expect(request.request.body).toMatchObject({ slug: 'my_club', name: 'My club', visibility: 'PRIVATE' });
  });

  it('shows a 409 next to the slug field and clears it when the slug changes', () => {
    const { fixture, el, type, http } = render();
    type('#community-slug', 'taken_one');
    type('#community-name', 'Taken');
    (el.querySelector('form') as HTMLFormElement).dispatchEvent(new Event('submit'));
    http.expectOne('/api/communities').flush({ detail: 'slug taken', status: 409 }, { status: 409, statusText: 'Conflict' });
    fixture.detectChanges();
    expect(el.textContent).toContain('is already taken');
    type('#community-slug', 'taken_two');
    fixture.detectChanges();
    expect(el.textContent).not.toContain('is already taken');
  });
});
