// Flow P4-4: the shell, communities and the admin area with THREE users in separate browser contexts.
//   Alice owns a public and a private community, Bob joins the public one (and is an outsider to the private one),
//   Cara asks to join the private one, is approved, then removed. Bob also calls the admin API directly with his token.
// Screenshots go to SHOTS (run with SHOTS=docs/screenshots/p4-4).
import { check, step, newUser, shot, BASE, API } from '../lib.mjs';

export const name = 'p4-4';

async function api(method, token, path, body) {
  const response = await fetch(`${API}${path}`, {
    method,
    headers: { ...(token ? { Authorization: `Bearer ${token}` } : {}), ...(body ? { 'Content-Type': 'application/json' } : {}) },
    body: body ? JSON.stringify(body) : undefined,
  });
  return response.status;
}

async function token(who) {
  const response = await fetch(`${API}/api/auth/login`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ email: who.email, password: who.password }),
  });
  return (await response.json()).accessToken;
}

export async function run(browser) {
  const run = Date.now().toString(36).slice(-5);
  const open = `p4o_${run}`;
  const closed = `p4c_${run}`;
  const person = (n) => ({ name: `${n}_${run}`, email: `${n}-${run}@example.com`, password: 'correct horse battery' });
  const alice = person('alice'), bob = person('bob'), cara = person('cara');
  const A = await newUser(browser), B = await newUser(browser), C = await newUser(browser);

  async function register(page, who) {
    await page.goto(`${BASE}/register`);
    await page.fill('#register-email', who.email);
    await page.fill('#register-username', who.name);
    await page.fill('#register-password', who.password);
    await page.click('button[type=submit]');
    await page.waitForURL(`${BASE}/`);
    await page.waitForSelector('[data-testid="signed-in-as"]:has-text("u/")');
  }
  const sidebar = (page) => page.locator('[data-testid=my-communities]').innerText();
  const button = (page) => page.locator('[data-testid=membership-button]').first();

  step('0. Home feed: loading skeleton and empty state (the two shots use intercepted /api/popular responses)');
  {
    const P = await newUser(browser);
    // the test reloads while this is still waiting, which cancels the request: continue() then throws "Route is already handled" (expected, so swallowed)
    await P.route('**/api/popular*', async (route) => { await new Promise((r) => setTimeout(r, 2500)); await route.continue().catch(() => {}); });
    await P.goto(`${BASE}/`);
    await P.waitForSelector('[data-testid=feed-loading]');
    check(true, 'the loading skeleton is visible while /api/popular is slow');
    await shot(P, '01-home-loading');
    await P.unroute('**/api/popular*');
    await P.route('**/api/popular*', (route) => route.fulfill({ json: { items: [], page: 0, size: 20, hasNext: false } }));
    await P.reload();
    await P.waitForSelector('[data-testid=empty-feed]');
    check((await P.locator('[data-testid=empty-feed]').innerText()).includes('Nothing has been posted in this window'), 'empty state text');
    await shot(P, '02-home-empty');
    await P.unroute('**/api/popular*');
    await P.reload();
    await P.waitForSelector('[data-testid=popular-feed], [data-testid=empty-feed]');
    await shot(P, '03-home-real');
    await P.context().close();
  }

  step('1. Register Alice, Bob and Cara');
  await register(A, alice);
  await register(B, bob);
  await register(C, cara);
  check((await A.locator('[data-testid=signed-in-as]').innerText()).trim() === `u/${alice.name}`, 'Alice is signed in');
  check((await sidebar(A)).includes('not joined any'), 'a new user has no communities in the sidebar');
  await shot(A, '04-shell-new-user');

  step('2. Public community: Alice creates it, Bob joins it');
  await A.goto(`${BASE}/create-community`);
  await A.fill('#community-slug', open);
  await A.fill('#community-name', `Open ${run}`);
  await A.fill('#community-description', 'Anyone can read and join.');
  check((await A.locator('input[value=PUBLIC]').isChecked()), 'Public is the default');
  await shot(A, '05-create-community-form');
  await A.click('button[type=submit]');
  await A.waitForURL(`${BASE}/c/${open}`);
  await A.waitForSelector('[data-testid=community-card]');
  check((await A.locator('[data-testid=visibility-badge]').innerText()).trim() === 'Public', 'card says Public');
  check((await A.locator('[data-testid=member-count]').innerText()).trim() === '1', 'member count 1 (the owner)');
  check((await sidebar(A)).includes(`c/${open}`) && (await sidebar(A)).includes('owner'), 'the sidebar lists it with an owner badge');
  await shot(A, '06-public-community-owner');

  await B.goto(`${BASE}/c/${open}`);
  await B.waitForSelector('[data-testid=membership-button]');
  check((await button(B).innerText()).trim() === 'Join', 'Bob sees "Join"');
  await button(B).click();
  await B.waitForSelector('[data-testid=membership-button]:has-text("Joined")');
  check(true, 'Bob now sees "Joined"');
  await B.reload();
  await B.waitForSelector('[data-testid=member-count]');
  check((await B.locator('[data-testid=member-count]').innerText()).trim() === '2', 'member count is 2 after the reload');
  check((await sidebar(B)).includes(`c/${open}`), 'the sidebar lists the community for Bob');
  await shot(B, '07-public-community-joined');

  step('3. Private community: Cara asks, the locked page and Pending');
  await A.goto(`${BASE}/create-community`);
  await A.fill('#community-slug', closed);
  await A.fill('#community-name', `Closed ${run}`);
  await A.fill('#community-description', 'Members only.');
  await A.check('input[value=PRIVATE]');
  await A.click('button[type=submit]');
  await A.waitForURL(`${BASE}/c/${closed}`);
  await A.waitForSelector('[data-testid=community-card]');
  check((await A.locator('[data-testid=visibility-badge]').innerText()).trim() === 'Private', 'card says Private');
  const aliceToken = await token(alice);
  check((await api('POST', aliceToken, `/api/communities/${closed}/posts`, { title: 'Secret plans', body: 'Only for members.' })) === 201, 'Alice posts in the private community');

  await C.goto(`${BASE}/c/${closed}`);
  await C.waitForSelector('[data-testid=locked-community]');
  const locked = await C.locator('[data-testid=locked-community]').innerText();
  check(locked.includes('This community is private') && locked.includes('Members only.'), 'Cara sees the locked page with the description');
  check(!(await C.content()).includes('Secret plans'), 'no post is visible to Cara');
  check((await button(C).innerText()).trim() === 'Request to join', 'the button says "Request to join"');
  await shot(C, '08-private-locked');
  await button(C).click();
  await C.waitForSelector('[data-testid=pending-note]');
  check((await button(C).innerText()).includes('Pending'), 'the button says Pending');
  await shot(C, '09-private-pending');
  await C.reload();
  await C.waitForSelector('[data-testid=pending-note]');
  check(true, 'still pending after a reload');

  step('4. Alice approves Cara in the admin area; Cara gets in');
  await A.goto(`${BASE}/c/${closed}/admin`);
  await A.waitForSelector('#tab-requests');
  await A.click('#tab-requests');
  await A.waitForSelector('[data-testid=join-requests]');
  check((await A.locator('[data-testid=join-requests]').innerText()).includes(`u/${cara.name}`), 'Cara is in the join requests');
  await shot(A, '10-admin-join-requests');
  await A.click(`button[aria-label="Approve ${cara.name}"]`);
  await A.waitForSelector('[data-testid=no-requests]');
  check(true, 'the request leaves the list');
  await C.reload();
  await C.waitForSelector('[data-testid=community-card]');
  check((await C.locator('[data-testid=locked-community]').count()) === 0, 'Cara is no longer locked out');
  // the card renders before the post list arrives: wait for the post (the check below still fails if it never does)
  await C.waitForSelector('text=Secret plans', { timeout: 5000 }).catch(() => {});
  check((await C.content()).includes('Secret plans'), 'Cara now sees the private post');
  check((await sidebar(C)).includes(`c/${closed}`), 'the sidebar lists the private community for Cara');
  await shot(C, '11-private-member');

  step('5. Bob (outsider to the private community, plain member of the public one) cannot manage anything');
  const bobToken = await token(bob);
  const forbidden = [
    ['GET', `/api/communities/${closed}/members`],
    ['GET', `/api/communities/${closed}/join-requests`],
    ['GET', `/api/communities/${closed}/reports`],
    ['PUT', `/api/communities/${closed}/join-requests/${cara.name}`, { decision: 'APPROVE' }],
    ['DELETE', `/api/communities/${closed}/members/${cara.name}`],
    ['PUT', `/api/communities/${closed}/members/${cara.name}/role`, { role: 'ADMIN' }],
    ['GET', `/api/communities/${open}/members`],
    ['GET', `/api/communities/${open}/reports`],
    ['DELETE', `/api/communities/${open}/members/${alice.name}`],
    ['DELETE', `/api/communities/${open}`],
  ];
  for (const [method, path, body] of forbidden) {
    const status = await api(method, bobToken, path, body);
    check(status === 403, `${method} ${path} with Bob's token -> ${status} (expected 403)`);
  }
  check((await api('GET', null, `/api/communities/${closed}/members`)) === 401, 'no token at all -> 401');
  await B.goto(`${BASE}/c/${closed}/admin`);
  await B.waitForSelector('[data-testid=no-access], .alert');
  check((await B.locator('[data-testid=no-access]').count()) === 1, 'the admin page shows "no access" to Bob');
  await shot(B, '12-admin-no-access');
  await B.goto(`${BASE}/c/${open}/admin`);
  await B.waitForSelector('[data-testid=no-access]');
  check(true, 'also on the public community where Bob is a plain member');

  step('6. Alice removes Cara; Cara is locked out again, also at the API');
  await A.goto(`${BASE}/c/${closed}/admin`);
  await A.waitForSelector('[data-testid=members-table]');
  await shot(A, '13-admin-members');
  await A.click(`button[aria-label="Remove ${cara.name}"]`);
  await A.waitForSelector(`button[aria-label="Remove ${cara.name}"]`, { state: 'detached' });
  await C.reload();
  await C.waitForSelector('[data-testid=locked-community]');
  check(!(await C.content()).includes('Secret plans'), 'Cara no longer sees the private post');
  check(!(await sidebar(C)).includes(`c/${closed}`), 'the community left Cara\'s sidebar');
  const caraToken = await token(cara);
  check((await api('GET', caraToken, `/api/communities/${closed}/feed`)) === 403, 'Cara\'s feed request is a 403 now');
  await shot(C, '14-removed-member-locked');

  step('7. The owner deletes the public community by typing its name; it is gone for everyone');
  await A.goto(`${BASE}/c/${open}/admin`);
  await A.waitForSelector('[data-testid=delete-community]');
  await A.click('[data-testid=delete-community]');
  const confirm = A.locator('[role=dialog] .btn--danger');
  check(await confirm.isDisabled(), 'the delete button is disabled until the name is typed');
  await A.fill('[role=dialog] input', `Open ${run}`);
  await shot(A, '15-admin-delete-confirm');
  await confirm.click();
  await A.waitForURL(`${BASE}/communities`);
  await B.goto(`${BASE}/c/${open}`);
  await B.waitForSelector('h1:has-text("Page not found")');
  check(true, 'Bob gets the not-found page for the deleted community');
  await shot(B, '16-deleted-not-found');

  step('8. Narrow screen: the sidebar is a drawer');
  const N = await newUser(browser);
  await N.setViewportSize({ width: 400, height: 760 });
  await N.goto(`${BASE}/popular`);
  check(!(await N.locator('#sidebar').isVisible()), 'the sidebar is hidden at 400px');
  await N.click('.menu-button');
  await N.waitForSelector('#sidebar.is-open');
  check(await N.locator('#sidebar').isVisible(), 'the menu button opens it');
  await shot(N, '17-shell-narrow-drawer');
  await N.context().close();
  await C.setViewportSize({ width: 400, height: 760 });
  await C.goto(`${BASE}/c/${closed}`);
  await C.waitForSelector('[data-testid=locked-community]');
  await shot(C, '18-locked-narrow', true);

  // clean up what this run made
  await api('DELETE', aliceToken, `/api/communities/${closed}`);
  for (const page of [A, B, C]) await page.context().close();
}
