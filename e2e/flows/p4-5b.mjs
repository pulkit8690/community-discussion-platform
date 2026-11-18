// Flow P4-5b: the UI gaps of P4-5: Save on cards and comments, the sort dropdown with URL state, infinite scroll, the post card
// menu (Report, Delete, Remove) with confirm dialogs and toasts, comment sort, collapse, inline edit, [removed] vs [deleted].
// Alice owns the community (a moderator), Bob is an ordinary member. Data is created through the API; every check is in a real browser.
// Screenshots go to SHOTS (run with SHOTS=docs/screenshots/p4-5b).
import { check, step, newUser, shot, BASE, API } from '../lib.mjs';

export const name = 'p4-5b';

async function call(method, token, path, body) {
  const response = await fetch(`${API}${path}`, {
    method,
    headers: { ...(token ? { Authorization: `Bearer ${token}` } : {}), ...(body ? { 'Content-Type': 'application/json' } : {}) },
    body: body ? JSON.stringify(body) : undefined,
  });
  const text = await response.text();
  return { status: response.status, json: text ? JSON.parse(text) : null };
}
const login = async (who) => (await call('POST', null, '/api/auth/login', { email: who.email, password: who.password })).json.accessToken;

export async function run(browser) {
  const run = Date.now().toString(36).slice(-5);
  const person = (n) => ({ name: `${n}_${run}`, email: `${n}-${run}@example.com`, password: 'correct horse battery' });
  const alice = person('alice'), bob = person('bob');
  const A = await newUser(browser), B = await newUser(browser);
  const slug = `p5b_${run}`;

  async function register(page, who) {
    await page.goto(`${BASE}/register`);
    await page.fill('#register-email', who.email);
    await page.fill('#register-username', who.name);
    await page.fill('#register-password', who.password);
    await page.click('button[type=submit]');
    await page.waitForURL(`${BASE}/`);
    await page.waitForSelector('[data-testid="signed-in-as"]:has-text("u/")');
  }
  const cards = (page) => page.locator('app-post-card');
  const menuItem = (page, text) => page.locator('[role=menuitem]', { hasText: text });
  const toast = (page) => page.locator('[data-testid=toast]').last();
  const titles = (page) => page.locator('app-post-card h2').allInnerTexts();

  step('1. Setup: two users, a public community with 45 posts, three comments with a reply, a few votes');
  await register(A, alice);
  await register(B, bob);
  const at = await login(alice), bt = await login(bob);
  check((await call('POST', at, '/api/communities', { slug, name: `Feed ${run}`, description: 'Many posts', visibility: 'PUBLIC' })).status === 201, 'Alice creates the community');
  check((await call('PUT', bt, `/api/communities/${slug}/membership`)).status === 200, 'Bob joins it');
  const ids = [];
  for (let i = 1; i <= 45; i++) {
    ids.push((await call('POST', at, `/api/communities/${slug}/posts`, { title: `Post ${String(i).padStart(2, '0')} ${run}`, body: `Body ${i}` })).json.id);
  }
  check(ids.length === 45 && ids.every(Boolean), '45 posts exist');
  // Bob upvotes post 7 and 3: they become the top posts
  await call('PUT', bt, `/api/posts/${ids[6]}/vote`, { value: 1 });
  await call('PUT', bt, `/api/posts/${ids[2]}/vote`, { value: 1 });
  const bobPost = (await call('POST', bt, `/api/communities/${slug}/posts`, { title: `Bob's own post ${run}`, body: 'by Bob' })).json.id;
  const bobPost2 = (await call('POST', bt, `/api/communities/${slug}/posts`, { title: `Bob's second post ${run}`, body: 'by Bob again' })).json.id;
  // a thread: Alice's three comments (A1 oldest), Bob upvotes A1 so it is the top one; A1 has a reply by Bob
  const thread = ids[10];
  const c1 = (await call('POST', at, `/api/posts/${thread}/comments`, { body: `First comment ${run}` })).json.id;
  const c2 = (await call('POST', at, `/api/posts/${thread}/comments`, { body: `Second comment ${run}` })).json.id;
  const c3 = (await call('POST', at, `/api/posts/${thread}/comments`, { body: `Third comment ${run}` })).json.id;
  await call('PUT', bt, `/api/comments/${c1}/vote`, { value: 1 });
  const reply = (await call('POST', bt, `/api/comments/${c1}/replies`, { body: `Bob replies ${run}` })).json.id;
  const bobComment = (await call('POST', bt, `/api/posts/${thread}/comments`, { body: `Bob's own comment ${run}` })).json.id;
  const bobComment2 = (await call('POST', bt, `/api/posts/${thread}/comments`, { body: `Bob's second comment ${run}` })).json.id;

  step('2. Save on post cards: toast, state kept after a reload, listed on /saved');
  await B.goto(`${BASE}/c/${slug}?sort=new`);
  await cards(B).first().waitFor();
  check((await cards(B).count()) === 20, 'the first page shows 20 cards');
  const first = cards(B).filter({ hasText: `Post 45 ${run}` });
  await first.locator('[data-testid=save-button]').click();
  await B.waitForSelector('[data-testid=toast]');
  check((await toast(B).innerText()).includes('Saved'), 'a toast confirms the save');
  // the label can lag the toast by one render: wait for it (the check below still fails if it never arrives)
  await first.locator('[data-testid=save-button]:has-text("Saved")').waitFor({ timeout: 5000 }).catch(() => {});
  check((await first.locator('[data-testid=save-button]').innerText()).includes('Saved'), 'the button now reads Saved');
  await shot(B, '01-save-toast');
  await B.reload();
  await cards(B).first().waitFor();
  await B.waitForFunction((t) => [...document.querySelectorAll('app-post-card')].some((c) => c.textContent.includes(t) && c.textContent.includes('Saved')), `Post 45 ${run}`);
  check(true, 'after a reload the card still reads Saved (post-states)');
  await B.goto(`${BASE}/saved`);
  await B.waitForSelector('[data-testid=saved-list]');
  check((await B.locator('[data-testid=saved-list]').innerText()).includes(`Post 45 ${run}`), 'it is listed on /saved');
  await B.goto(`${BASE}/c/${slug}?sort=new`);
  await cards(B).first().waitFor();
  await B.waitForFunction((t) => [...document.querySelectorAll('app-post-card')].some((c) => c.textContent.includes(t) && c.textContent.includes('Saved')), `Post 45 ${run}`);
  await cards(B).filter({ hasText: `Post 45 ${run}` }).locator('[data-testid=save-button]').click();
  await B.waitForFunction((t) => [...document.querySelectorAll('app-post-card')].some((c) => c.textContent.includes(t) && !c.textContent.includes('Saved')), `Post 45 ${run}`);
  let left = 1;
  for (let i = 0; i < 20 && left !== 0; i++) { await B.waitForTimeout(250); left = (await call('GET', bt, '/api/me/saved')).json.items.length; }
  check(left === 0, 'unsaving on the card removes it on the server too');

  step('3. Sort dropdown with URL state and the time filter');
  await B.goto(`${BASE}/c/${slug}`);
  await cards(B).first().waitFor();
  check((await B.locator('[data-testid=sort-select]').inputValue()) === 'hot', 'the default sort is Hot');
  check((await B.locator('[data-testid=period-select]').count()) === 0, 'no time filter for Hot');
  await B.selectOption('[data-testid=sort-select]', 'top');
  await B.waitForURL(/sort=top/);
  await B.waitForFunction((t) => document.querySelector('app-post-card h2')?.textContent.includes(t), `Post 07 ${run}`);
  check(true, 'Top: the most voted post is first (Post 07)');
  check((await B.locator('[data-testid=period-select]').count()) === 1, 'Top shows the time filter');
  await B.selectOption('[data-testid=period-select]', 'week');
  await B.waitForURL(/t=week/);
  check(new URL(B.url()).searchParams.get('sort') === 'top', 'the URL keeps sort=top and adds t=week');
  await shot(B, '02-sort-top-week');
  await B.selectOption('[data-testid=sort-select]', 'new');
  await B.waitForFunction(() => !new URL(location.href).searchParams.has('t') && new URL(location.href).searchParams.get('sort') === 'new');
  await B.waitForFunction((t) => document.querySelector('app-post-card h2')?.textContent.includes(t), `Bob's second post ${run}`);
  check(true, 'New: the newest post first, and t is dropped from the URL');
  await B.goBack();
  await B.waitForURL(/t=week/);
  check((await B.locator('[data-testid=sort-select]').inputValue()) === 'top', 'Back restores Top with the week filter');
  await B.goto(`${BASE}/c/${slug}?sort=controversial&t=nonsense`);
  await cards(B).first().waitFor();
  check((await B.locator('[data-testid=sort-select]').inputValue()) === 'controversial', 'a link with ?sort=controversial opens that sort; a bad t falls back');
  await B.goto(`${BASE}/c/${slug}?sort=garbage`);
  await cards(B).first().waitFor();
  check((await B.locator('[data-testid=sort-select]').inputValue()) === 'hot', 'an unknown sort in the URL means Hot');

  step('4. Infinite scroll: 47 posts, no duplicates, an end marker');
  await B.goto(`${BASE}/c/${slug}?sort=new`);
  await cards(B).first().waitFor();
  check((await cards(B).count()) === 20, 'starts with 20');
  let last = 0;
  for (let i = 0; i < 12; i++) {
    await B.evaluate(() => window.scrollTo(0, document.body.scrollHeight));
    await B.waitForTimeout(500);
    const n = await cards(B).count();
    if (n === last && (await B.locator('[data-testid=end-of-feed]').count()) === 1) break;
    last = n;
  }
  await B.waitForSelector('[data-testid=end-of-feed]');
  const total = await cards(B).count();
  check(total === 47, `scrolling loaded every post (${total} of 47)`);
  const postIds = await B.locator('app-post-card li').evaluateAll((els) => els.map((e) => e.getAttribute('data-post-id')));
  check(new Set(postIds).size === postIds.length, 'no duplicate cards');
  check((await B.locator('[data-testid=end-of-feed]').innerText()).includes('reached the end'), 'the end-of-feed marker shows');
  await shot(B, '03-infinite-scroll-end');

  step('5. Card menu: Report for someone else, with a toast; the moderator sees Remove');
  await B.goto(`${BASE}/c/${slug}?sort=new`);
  await cards(B).first().waitFor();
  const alicesCard = cards(B).filter({ hasText: `Post 45 ${run}` });
  await alicesCard.locator('button[aria-label="More actions for post"]').click();
  await B.locator('[role=menuitem]').first().waitFor();
  check((await B.locator('[role=menuitem]').allInnerTexts()).join() === 'Report', 'Bob sees only Report on Alice\'s post');
  await menuItem(B, 'Report').click();
  await B.waitForSelector('[role=dialog]');
  await B.selectOption('[role=dialog] select', 'SPAM');
  await B.fill('[role=dialog] textarea', 'Looks like an ad');
  await shot(B, '04-report-dialog');
  await B.click('[role=dialog] button:has-text("Send report")');
  await B.waitForSelector('[data-testid=toast]:has-text("moderators")');
  check(true, 'a toast thanks the reporter');
  const reports = await call('GET', at, `/api/communities/${slug}/reports`);
  check(reports.json.items.length === 1 && reports.json.items[0].reason === 'SPAM', 'the report is in the moderators list');

  await A.goto(`${BASE}/c/${slug}?sort=new`);
  await cards(A).first().waitFor();
  const bobsCard = cards(A).filter({ hasText: `Bob's own post ${run}` });
  await bobsCard.locator('button[aria-label="More actions for post"]').click();
  await A.locator('[role=menuitem]').first().waitFor();
  check((await A.locator('[role=menuitem]').allInnerTexts()).join('|').includes('Remove'), 'Alice (owner) sees Remove on Bob\'s post');
  await menuItem(A, 'Remove').click();
  await A.waitForSelector('[role=dialog]');
  await shot(A, '05-remove-confirm');
  await A.click('[role=dialog] button:has-text("Remove post")');
  await A.waitForSelector('[data-testid=toast]:has-text("removed")');
  check((await cards(A).filter({ hasText: `Bob's own post ${run}` }).count()) === 0, 'the removed post leaves the feed');

  step('6. The author deletes her own post from the card menu (confirm, toast)');
  await B.goto(`${BASE}/c/${slug}?sort=new`);
  await cards(B).first().waitFor();
  const mine = cards(B).filter({ hasText: `Bob's second post ${run}` });
  await mine.locator('button[aria-label="More actions for post"]').click();
  await B.locator('[role=menuitem]').first().waitFor();
  check((await B.locator('[role=menuitem]').allInnerTexts()).join() === 'Delete', 'the author sees Delete (no Report on her own post)');
  await menuItem(B, 'Delete').click();
  await B.waitForSelector('[role=dialog]');
  await B.click('[role=dialog] button:has-text("Delete")');
  await B.waitForSelector('[data-testid=toast]:has-text("deleted")');
  check((await cards(B).filter({ hasText: `Bob's second post ${run}` }).count()) === 0, 'the deleted post leaves the feed');
  check((await call('GET', null, `/api/posts/${bobPost2}`)).json.post.deleted === true, 'and is soft-deleted on the server');

  step('7. Thread: comment sort, collapse, inline edit');
  await B.goto(`${BASE}/posts/${thread}`);
  await B.waitForSelector('[data-testid=comment-sort]');
  const firstComment = () => B.locator('.comment-list > .comment [data-testid=comment-body]').first().innerText();
  check((await firstComment()).includes('First comment'), 'Best: the voted comment is first');
  await B.selectOption('[data-testid=comment-sort]', 'new');
  await B.waitForURL(/commentSort=new/);
  await B.waitForFunction(() => document.querySelector('.comment-list > .comment [data-testid=comment-body]')?.textContent.includes('second comment'));
  check(true, 'New: the newest comment is first, and the URL has commentSort=new');
  await B.selectOption('[data-testid=comment-sort]', 'top');
  await B.waitForURL(/commentSort=top/);
  await B.waitForFunction(() => document.querySelector('.comment-list > .comment [data-testid=comment-body]')?.textContent.includes('First comment'));
  check(true, 'Top: the highest score first');
  await shot(B, '06-comment-sort-top');
  await B.reload();
  await B.waitForSelector('[data-testid=comment-sort]');
  check((await B.locator('[data-testid=comment-sort]').inputValue()) === 'top', 'the sort survives a reload');

  const firstTop = B.locator('.comment-list > .comment').first();
  check((await firstTop.locator('.comment--reply').count()) === 1, 'the first comment has its reply');
  await firstTop.locator('[data-testid=collapse]').click();
  check((await firstTop.locator('[data-testid=hidden-note]').innerText()).includes('1 reply hidden'), 'collapsing hides the reply and says so');
  check((await firstTop.locator('.comment--reply').count()) === 0, 'the reply is not rendered while collapsed');
  await shot(B, '07-comment-collapsed');
  await firstTop.locator('[data-testid=collapse]').click();
  await firstTop.locator('.comment--reply').first().waitFor();
  check((await firstTop.locator('.comment--reply').count()) === 1, 'expanding brings it back');

  const bobsComment = B.locator('.comment', { hasText: `Bob's own comment ${run}` }).first();
  await bobsComment.locator('button[aria-label="More actions for comment"]').first().click();
  await B.locator('[role=menuitem]').first().waitFor();
  const own = (await B.locator('[role=menuitem]').allInnerTexts()).map((t) => t.trim()).join();
  check(own === 'Edit,Delete', `the author gets Edit and Delete on a comment (${own})`);
  await menuItem(B, 'Edit').click();
  await B.waitForSelector('.edit-form textarea');
  await B.fill('.edit-form textarea', `Bob's own comment, edited ${run}`);
  await shot(B, '08-inline-edit');
  await B.click('.edit-form button:has-text("Save")');
  await B.waitForSelector('[data-testid=toast]:has-text("edit")');
  await B.waitForFunction(() => !document.querySelector('.edit-form'));
  // the form closes before the list shows the label: wait for it (the check below still fails if it never arrives)
  await B.locator('.comment', { hasText: `edited ${run}` }).locator('[data-testid=edited-label]').waitFor({ timeout: 5000 }).catch(() => {});
  check((await B.locator('.comment', { hasText: `edited ${run}` }).locator('[data-testid=edited-label]').count()) === 1, 'the comment shows the "edited" label');

  step('8. [removed] and [deleted] look different; Save on the post and on a comment');
  await A.goto(`${BASE}/posts/${thread}?commentSort=new`);
  await A.waitForSelector('[data-testid=comment-sort]');
  const bobsSecond = A.locator('.comment', { hasText: `Bob's second comment ${run}` }).first();
  await bobsSecond.locator('button[aria-label="More actions for comment"]').first().click();
  await A.locator('[role=menuitem]').first().waitFor();
  const modItems = (await A.locator('[role=menuitem]').allInnerTexts()).map((t) => t.trim()).join('|');
  check(modItems.includes('Remove'), `the moderator sees Remove on Bob own comment (${modItems})`);
  await menuItem(A, 'Remove').click();
  await A.click('[role=dialog] button:has-text("Remove comment")');
  await A.waitForSelector('[data-testid=comment-body].removed');
  check(true, 'the removed comment shows [removed]');
  await B.goto(`${BASE}/posts/${thread}?commentSort=new`);
  await B.waitForSelector('[data-testid=comment-body].removed');
  await B.locator('.comment', { hasText: `edited ${run}` }).locator('button[aria-label="More actions for comment"]').click();
  await menuItem(B, 'Delete').click();
  await B.click('[role=dialog] button:has-text("Delete")');
  await B.waitForSelector('[data-testid=comment-body].deleted');
  const rule = (sel) => B.locator(sel).first().evaluate((e) => getComputedStyle(e).borderLeftWidth);
  const removedRule = await rule('[data-testid=comment-body].removed');
  const deletedRule = await rule('[data-testid=comment-body].deleted');
  check(removedRule !== '0px' && deletedRule === '0px', `[removed] has a left rule and [deleted] does not (${removedRule} / ${deletedRule})`);
  await shot(B, '09-removed-and-deleted');
  await B.locator('[data-testid=save-post]').click();
  await B.waitForSelector('[data-testid=toast]:has-text("Saved")');
  await B.locator('[data-testid=save-comment]').first().click();
  await B.waitForSelector('[data-testid=toast]:has-text("Comment saved")');
  const saved = (await call('GET', bt, '/api/me/saved')).json.items.map((i) => i.type).sort().join();
  check(saved === 'COMMENT,POST', `the post and the comment are saved on the server (${saved})`);
  await B.goto(`${BASE}/saved`);
  await B.waitForSelector('[data-testid=saved-list]');
  check((await B.locator('[data-testid=saved-list] li').count()) === 2, '/saved lists both, reached entirely from the UI');
  await shot(B, '10-saved-from-ui');

  await call('DELETE', at, `/api/communities/${slug}`);
  for (const page of [A, B]) await page.context().close();
}
