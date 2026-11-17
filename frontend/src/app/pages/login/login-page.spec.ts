import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { vi } from 'vitest';
import { fakeJwt } from '../../core/testing';
import { LoginPage } from './login-page';

describe('LoginPage', () => {
  beforeEach(() => {
    localStorage.clear();
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
  });

  afterEach(() => localStorage.clear());

  function create() {
    const fixture = TestBed.createComponent(LoginPage);
    fixture.detectChanges();
    const root = fixture.nativeElement as HTMLElement;
    const email = root.querySelector<HTMLInputElement>('#login-email')!;
    const password = root.querySelector<HTMLInputElement>('#login-password')!;
    const submit = root.querySelector<HTMLButtonElement>('button[type="submit"]')!;
    const type = async (input: HTMLInputElement, value: string) => {
      input.value = value;
      input.dispatchEvent(new Event('input'));
      await fixture.whenStable();
    };
    return { fixture, root, email, password, submit, type };
  }

  it('has labelled inputs, validates before sending, shows the server problem, and disables the button while submitting', async () => {
    const http = TestBed.inject(HttpTestingController);
    const { fixture, root, email, password, submit, type } = create();

    // labels are tied to their inputs
    expect(root.querySelector('label[for="login-email"]')?.textContent).toContain('Email');
    expect(root.querySelector('label[for="login-password"]')?.textContent).toContain('Password');
    expect(submit.disabled).toBe(false);

    // empty submit: field errors, and nothing is sent
    submit.click();
    await fixture.whenStable();
    expect(root.textContent).toContain('Enter your email address.');
    http.expectNone('/api/auth/login');

    // a wrong password: the button is disabled while the request is in flight, then the server detail is shown
    await type(email, 'me@example.com');
    await type(password, 'wrong password');
    submit.click();
    await fixture.whenStable();
    expect(submit.disabled).toBe(true);
    const request = http.expectOne('/api/auth/login');
    expect(request.request.body).toEqual({ email: 'me@example.com', password: 'wrong password' });
    request.flush(
      { type: 'about:blank', title: 'Authentication failed', status: 401, detail: 'Invalid email or password.' },
      { status: 401, statusText: 'Unauthorized' },
    );
    await fixture.whenStable();

    expect(root.querySelector('[role="alert"]')?.textContent).toContain('Invalid email or password.');
    expect(submit.disabled).toBe(false);
  });

  it('on success loads the profile and goes to the home page', async () => {
    const http = TestBed.inject(HttpTestingController);
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigateByUrl').mockResolvedValue(true);
    const { fixture, email, password, submit, type } = create();

    await type(email, 'me@example.com');
    await type(password, 'right password');
    submit.click();
    await fixture.whenStable();
    http.expectOne('/api/auth/login').flush({ accessToken: fakeJwt(Math.floor(Date.now() / 1000) + 3600), tokenType: 'Bearer', expiresIn: 3600 });
    http.expectOne('/api/me').flush({ id: 1, email: 'me@example.com', createdAt: '2026-06-01T12:00:00Z' });
    await fixture.whenStable();

    expect(navigate).toHaveBeenCalledWith('/');
  });
});
