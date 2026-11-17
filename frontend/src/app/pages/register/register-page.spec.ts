import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { RegisterPage } from './register-page';

describe('RegisterPage username', () => {
  let http: HttpTestingController;

  beforeEach(() => {
    localStorage.clear();
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])] });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => localStorage.clear());

  function create() {
    const fixture = TestBed.createComponent(RegisterPage);
    fixture.detectChanges();
    const root = fixture.nativeElement as HTMLElement;
    const type = async (selector: string, value: string) => {
      const input = root.querySelector<HTMLInputElement>(selector)!;
      input.value = value;
      input.dispatchEvent(new Event('input'));
      input.dispatchEvent(new Event('blur'));
      await fixture.whenStable();
    };
    const fillOthers = async () => {
      await type('#register-email', 'new@example.com');
      await type('#register-password', 'a long enough password');
    };
    const submit = async () => {
      root.querySelector<HTMLButtonElement>('button[type="submit"]')!.click();
      await fixture.whenStable();
    };
    const usernameError = () => root.querySelector('#register-username + .field__hint + .field__error')?.textContent?.trim() ?? null;
    return { fixture, root, type, fillOthers, submit, usernameError };
  }

  it.each([
    ['', 'Choose a username.'],
    ['ab', 'Use 3 to 20 characters.'],
    ['has space', 'Use only letters, digits, underscore (_) and hyphen (-).'],
    ['dot.dot', 'Use only letters, digits, underscore (_) and hyphen (-).'],
    ['café', 'Use only letters, digits, underscore (_) and hyphen (-).'],
  ])('rejects the username %j before anything is sent: "%s"', async (username, message) => {
    const { fillOthers, type, submit, usernameError } = create();
    await fillOthers();
    await type('#register-username', username);
    await submit();

    expect(usernameError()).toBe(message);
    http.expectNone('/api/auth/register');
  });

  it.each(['abc', 'Ab_cd-12', 'a'.repeat(20)])('accepts the username %s and sends it with the email and password', async (username) => {
    const { fillOthers, type, submit, usernameError } = create();
    await fillOthers();
    await type('#register-username', username);
    await submit();

    expect(usernameError()).toBeNull();
    const request = http.expectOne('/api/auth/register');
    expect(request.request.body).toEqual({ email: 'new@example.com', username, password: 'a long enough password' });
  });

  it('shows the server message for a taken username and stays on the form', async () => {
    const { fixture, root, fillOthers, type, submit } = create();
    await fillOthers();
    await type('#register-username', 'taken_one');
    await submit();

    http.expectOne('/api/auth/register').flush(
      { title: 'Username taken', status: 409, detail: 'This username is already taken.' },
      { status: 409, statusText: 'Conflict' },
    );
    await fixture.whenStable();

    expect(root.querySelector('[role="alert"]')?.textContent).toContain('This username is already taken.');
    http.expectNone('/api/auth/login');
  });
});
