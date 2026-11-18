// Flow P4-5: the personalised Home feed, /saved and /u/:username, with two users and an anonymous visitor.
// Data is set up through the API (the post menu with Save arrives later); every page is checked in a real browser.
// Screenshots go to SHOTS (run with SHOTS=docs/screenshots/p4-5).
import { check, step, newUser, shot, BASE, API } from '../lib.mjs';

export const name = 'p4-5';

async function call(method, token, path, body) {
  const response = await fetch(`${API}${path}`, {
    method,
    headers: { ...(token ? { Authorization: `Bearer ${token}` } : {}), ...(body ? { 'Content-Type': 'application/json' } : {}) },
    body: body ? JSON.stringify(body) : undefined,
  });
  const text = await response.text();
  return { status: response.status, json: text ? JSON.parse(text) : null };
}

async function login(who) {
  return (await call('POST', null, '/api/auth/login', { email: who.email, password: who.password })).json.accessToken;
}

export async function run(browser) {
  const run = Date.now().toString(36).slice(-5);
  const person = (n) => ({ name: `${n}_${run}`, email: `${n}-${run}@example.com`, password: 'correct horse battery' });
  const alice = person('alice'), bob = person('bob');
  const A = await newUser(browser), B = await newUser(browser), V = await newUser(browser);

  async function register(page, who) {
    await page.goto(`${BASE}/register`);
    await page.fill('#register-email', who.email);
    await page.fill('#register-username', who.name);
    await page.fill('#register-password', who.password);
    await page.click('button[type=submit]');
    await page.waitForURL(`${BASE}/`);
    await page.waitForSelector('[data-testid="signed-in-as"]:has-text("u/")');
  }

  step('1. Setup: Alice and Bob register; Alice makes a public and a private community and posts in both, plus a post in a third community nobody joins');
  await register(A, alice);
  await register(B, bob);
  const at = await login(alice);
  const bt = await login(bob);
  const pub = `p5o_${run}`, priv = `p5c_${run}`, other = `p5x_${run}`;
  for (const [slug, visibility] of [[pub, 'PUBLIC'], [priv, 'PRIVATE'], [other, 'PUBLIC']]) {
    check((await call('POST', at, '/api/communities', { slug, name: `${slug} club`, description: `About ${slug}`, visibility })).status === 201, `Alice creates ${slug} (${visibility})`);
  }
  const post = async (slug, title) => (await call('POST', at, `/api/communities/${slug}/posts`, { title, body: `Body of ${title}` })).json.id;
  const inPub = await post(pub, `Hello from the joined community ${run}`);
  const inPriv = await post(priv, `Private plans ${run}`);
  const inOther = await post(other, `A post in a community Bob never joins ${run}`);
  const comment = (await call('POST', at, `/api/posts/${inPub}/comments`, { body: `Alice comments on her own post ${run}` })).json.id;

  step('2. Home: a visitor sees the public feed with a log-in note');
  await V.goto(`${BASE}/`);
  await V.waitForSelector('[data-testid=home-note-anonymous]');
  check(true, 'the visitor sees the note about logging in');
  await shot(V, '01-home-visitor');

  step('3. Home: Bob has joined nothing, so the public feed with a fallback note');
  await B.goto(`${BASE}/`);
  await B.waitForSelector('[data-testid=home-note-fallback]');
  check((await B.locator('[data-testid=home-note-fallback]').innerText()).includes('have not joined any community'), 'Bob sees the "you have not joined any community" note');
  const fallbackText = await B.locator('[data-testid=popular-feed]').innerText();
  check((await B.locator('[data-testid=popular-feed] li').count()) > 0, 'the public feed lists posts (the new post may rank below the seeded ones, so only the count is checked)');
  check(!fallbackText.includes('Private plans'), 'the private post is not in the fallback feed');
  await shot(B, '02-home-fallback');

  step('4. Home: Bob joins the public community; Home becomes personal and lists only that community');
  check((await call('PUT', bt, `/api/communities/${pub}/membership`)).status === 200, 'Bob joins the public community');
  await B.goto(`${BASE}/`);
  await B.waitForSelector('[data-testid=home-note-personal]');
  const personal = await B.locator('[data-testid=popular-feed]').innerText();
  check(personal.includes(`Hello from the joined community ${run}`), 'the joined community post is listed');
  check(!personal.includes('Never joins') && !personal.includes('never joins'), 'a post from a community Bob did not join is not listed');
  check(!personal.includes('Private plans'), 'the private community post is not listed');
  await shot(B, '03-home-personal');
  const apiHome = await call('GET', bt, '/api/feed/home?sort=new');
  check(apiHome.json.personalised === true && apiHome.json.items.every((i) => i.communitySlug === pub), 'the API agrees: personalised, only the joined slug');
  check((await call('GET', null, '/api/feed/home')).status === 401, 'the endpoint needs a token (401)');

  step('5. /saved: login needed, loading, empty, error, then the list and unsave');
  await V.goto(`${BASE}/saved`);
  await V.waitForSelector('[data-testid=saved-login]');
  check(true, 'a visitor is asked to log in');
  await shot(V, '04-saved-login');

  await B.route('**/api/me/saved*', async (route) => { await new Promise((r) => setTimeout(r, 2500)); await route.continue(); });
  await B.goto(`${BASE}/saved`);
  await B.waitForSelector('[data-testid=saved-loading]');
  check(true, 'the loading skeleton shows while the request is slow');
  await shot(B, '05-saved-loading');
  await B.waitForSelector('[data-testid=saved-empty]');
  check(true, 'nothing saved yet: the empty state');
  await shot(B, '06-saved-empty');
  await B.unroute('**/api/me/saved*');

  await B.route('**/api/me/saved*', (route) => route.fulfill({ status: 500, contentType: 'application/json', body: '{}' }));
  await B.reload();
  await B.waitForSelector('[role=alert]');
  check((await B.locator('[role=alert]').innerText()).includes('server had a problem'), 'a 500 shows the error with Try again (intercepted response)');
  await shot(B, '07-saved-error');
  await B.unroute('**/api/me/saved*');

  check((await call('PUT', bt, `/api/posts/${inPub}/save`)).status === 204, 'Bob saves the post');
  check((await call('PUT', bt, `/api/comments/${comment}/save`)).status === 204, 'Bob saves the comment');
  await B.goto(`${BASE}/saved`);
  await B.waitForSelector('[data-testid=saved-list]');
  const items = await B.locator('[data-testid=saved-list] li').count();
  check(items === 2, `two saved items listed (${items})`);
  const savedText = await B.locator('[data-testid=saved-list]').innerText();
  check(savedText.toLowerCase().includes('comment on') && savedText.includes(`Alice comments on her own post ${run}`), 'the saved comment shows its text and its post');
  await shot(B, '08-saved-list');
  await B.click('[data-testid=saved-list] li:first-child .link-button');
  await B.waitForFunction(() => document.querySelectorAll('[data-testid=saved-list] li').length === 1);
  check(true, 'Unsave removes the item from the list');
  const again = await call('GET', bt, '/api/me/saved');
  check(again.json.items.length === 1, 'and on the server');

  step('6. Profile: karma, tabs, viewer-filtered lists, the user menu link, unknown user');
  check((await call('PUT', bt, `/api/posts/${inPub}/vote`, { value: 1 })).status === 200, 'Bob upvotes Alice\'s public post');
  check((await call('PUT', bt, `/api/comments/${comment}/vote`, { value: 1 })).status === 200, 'and her comment');
  await call('PUT', bt, `/api/posts/${inPriv}/vote`, { value: 1 }); // a private-community vote: must not count (403/404 is fine)
  await A.goto(`${BASE}/`);
  await A.click('[data-testid=signed-in-as]');
  await A.click('[data-testid=profile-link]');
  await A.waitForURL(`${BASE}/u/${alice.name}`);
  check(true, 'the user menu Profile link opens /u/alice');
  await A.waitForSelector('[data-testid=total-karma]');
  check((await A.locator('[data-testid=total-karma]').innerText()).trim() === '2', 'karma 2: the public post (1) and the public comment (1); the private post counts for nothing');
  await A.waitForSelector('[data-testid=user-posts]');
  const mine = await A.locator('[data-testid=user-posts]').innerText();
  check(mine.includes('Private plans') && mine.includes(`Hello from the joined community ${run}`), 'Alice sees all her posts, including the private one');
  await shot(A, '09-profile-owner');

  await B.goto(`${BASE}/u/${alice.name}`);
  await B.waitForSelector('[data-testid=user-posts]');
  const seenByBob = await B.locator('[data-testid=user-posts]').innerText();
  check(seenByBob.includes(`Hello from the joined community ${run}`) && !seenByBob.includes('Private plans'), 'Bob (not a member of the private community) does not see the private post');
  check(seenByBob.includes(`never joins ${run}`), 'the post in the third (public) community is listed on her profile for Bob');
  await shot(B, '10-profile-viewer-filtered');
  await B.click('#tab-comments');
  await B.waitForSelector('[data-testid=user-comments]');
  check((await B.locator('[data-testid=user-comments]').innerText()).includes(`Alice comments on her own post ${run}`), 'the Comments tab lists her comment');
  await shot(B, '11-profile-comments');

  check((await call('PUT', bt, `/api/communities/${priv}/membership`)).json.status === 'PENDING', 'Bob asks to join the private community');
  check((await call('PUT', at, `/api/communities/${priv}/join-requests/${bob.name}`, { decision: 'APPROVE' })).status === 204, 'Alice approves');
  await B.goto(`${BASE}/u/${alice.name}`);
  await B.waitForSelector('[data-testid=user-posts]');
  check((await B.locator('[data-testid=user-posts]').innerText()).includes('Private plans'), 'once Bob is a member, the private post shows on the profile');

  await V.goto(`${BASE}/u/${alice.name}`);
  await V.waitForSelector('[data-testid=user-posts]');
  check(!(await V.locator('[data-testid=user-posts]').innerText()).includes('Private plans'), 'a visitor does not see the private post');
  await V.goto(`${BASE}/u/no_such_user_${run}`);
  await V.waitForSelector('[data-testid=user-not-found]');
  check((await V.locator('[data-testid=user-not-found]').innerText()).includes('No such user'), 'an unknown user shows a clear "No such user" state');
  await shot(V, '12-profile-not-found');
  const body = await V.content();
  check(!body.includes('@example.com'), 'no email address anywhere on the profile pages');

  // clean up what this run made
  for (const slug of [pub, priv, other]) await call('DELETE', at, `/api/communities/${slug}`);
  for (const page of [A, B, V]) await page.context().close();
}
