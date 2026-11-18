// Flow: usernames, community create/delete, post and comment deletes, with TWO users in separate browser contexts.
// Run through e2e/run.mjs (shared browser, BASE and screenshot folder come from there).
import { check, step, newUser, shot, BASE } from '../lib.mjs';

export const name = 'deletes';

export async function run(browser) {
const run = Date.now().toString(36).slice(-5);
const slug = `bk_${run}`;
const COMMUNITY_NAME = `Book Club ${run}`;
const alice = { name: `alice_${run}`, email: `alice-${run}@example.com`, password: 'correct horse battery' };
const bob = { name: `bob_${run}`, email: `bob-${run}@example.com`, password: 'correct horse battery' };
// The "..." menu is on every item for a signed-in person now (Report for other people items); Delete is only the author's.
async function menuItems(page, trigger) {
  await trigger.click();
  await page.locator('[role=menuitem]').first().waitFor();
  const items = (await page.locator('[role=menuitem]').allInnerTexts()).map((t) => t.trim());
  await page.keyboard.press('Escape');
  return items;
}
async function menusOffering(page, root, text) {
  let n = 0;
  const triggers = page.locator(`${root} app-item-menu button[aria-haspopup=menu]`);
  for (let i = 0; i < (await triggers.count()); i++) {
    if ((await menuItems(page, triggers.nth(i))).includes(text)) n++;
  }
  return n;
}
const A = await newUser(browser);
const B = await newUser(browser);
const header = (page) => page.locator('[data-testid="signed-in-as"]').innerText().then((t) => t.trim());
async function register(page, who, { shotName } = {}) {
  await page.goto(`${BASE}/register`);
  await page.fill('#register-email', who.email);
  await page.fill('#register-password', who.password);
  if (shotName) {
    await page.fill('#register-username', 'a b');
    await page.locator('#register-username').blur();
    await page.click('button[type=submit]');
    check((await page.locator('.field__error').innerText()).includes('Use only letters'), 'client-side message for "a b"');
    await shot(page, shotName);
  }
  await page.fill('#register-username', who.name);
  await page.click('button[type=submit]');
  await page.waitForURL(`${BASE}/`);
  await page.waitForSelector('[data-testid="signed-in-as"]:has-text("u/")');
}

step('1. Register with a username; the header shows u/username');
await register(A, alice, { shotName: '10b-register-validation' });
check((await header(A)) === `u/${alice.name}`, `A header = u/${alice.name}`);
await register(B, bob);
check((await header(B)) === `u/${bob.name}`, `B header = u/${bob.name}`);
// a taken username shows the server message
const C = await newUser(browser);
await C.goto(`${BASE}/register`);
await C.fill('#register-email', `other-${run}@example.com`);
await C.fill('#register-username', alice.name.toUpperCase()); // unique ignoring case
await C.fill('#register-password', 'correct horse battery');
await C.click('button[type=submit]');
await C.waitForSelector('[role=alert]');
check((await C.locator('[role=alert]').innerText()).includes('already taken'), 'taken username (other case) -> "This username is already taken."');
await shot(C, '10b-register-username-taken');
await C.context().close();

step('2. A creates a community: live slug validation, reserved word, then success');
await A.goto(`${BASE}/create-community`);
await A.fill('#community-slug', 'Ab');
check((await A.locator('.field__error').first().innerText()).includes('lowercase'), 'uppercase slug rejected live');
await A.fill('#community-slug', 'popular');
check((await A.locator('.field__error').first().innerText()).includes('reserved'), '"popular" is reserved, live');
await A.fill('#community-slug', 'java');
check((await A.locator('.field__error').count()) === 0, '"java" passes the local rules (only the server knows it is taken)');
await A.fill('#community-name', 'Whatever');
await A.click('button[type=submit]');
await A.waitForFunction(() => document.querySelector('.field__error')?.textContent.includes('already taken'));
check(true, 'taken slug -> the 409 shown inline next to the slug field');
await shot(A, '10b-create-community-validation');
await A.fill('#community-slug', slug);
await A.fill('#community-name', COMMUNITY_NAME);
await A.fill('#community-description', 'We read one book a month and argue about it.');
await A.click('button[type=submit]');
await A.waitForURL(`${BASE}/c/${slug}`);
await A.waitForSelector('.community-header h1');
check((await A.locator('.community-header h1').innerText()) === COMMUNITY_NAME, 'community page header shows the name');
check((await A.locator('[data-testid=admins]').innerText()).includes(`u/${alice.name}`), 'owner shown as u/alice in "Run by"');
check((await A.locator('[data-testid=admin-link]').count()) === 1, 'the owner sees "Manage this community"');
await shot(A, '10b-community-owner', true);

step('3. B sees the community without a delete button; the seeded one has none for anyone');
await B.goto(`${BASE}/c/${slug}`);
await B.waitForSelector('.community-header h1');
check((await B.locator('[data-testid=admin-link]').count()) === 0, 'B (not the owner) has no manage link');
await B.goto(`${BASE}/c/java`);
await B.waitForSelector('.community-header h1');
check((await B.locator('[data-testid=admin-link]').count()) === 0, 'seeded community: no manage link');
check((await B.locator('[data-testid=community-card]').innerText()).includes('starter community'), 'seeded community says it has no owner');
await A.goto(`${BASE}/c/java`);
await A.waitForSelector('.community-header h1');
check((await A.locator('[data-testid=admin-link]').count()) === 0, 'seeded community: none for A either');

step('4. A posts; B comments; A comments');
await A.goto(`${BASE}/c/${slug}`);
await A.fill('#post-title', 'What are we reading in December?');
await A.fill('#post-body', 'Suggestions welcome, the shorter the better.');
await A.click('button:has-text("Post")');
await A.waitForURL(/\/posts\/\d+$/);
const postUrl = A.url();
const postId = postUrl.split('/').pop();
check((await A.locator('[data-testid=post-author]').innerText()) === `u/${alice.name}`, 'thread shows u/alice (not an id)');
check((await A.locator('.post app-item-menu').count()) === 1, 'A has the "..." menu on her own post');
await A.fill('textarea[id^=comment-body-comment]', 'My vote: something short and sharp.');
await A.click('button:has-text("Comment")');
await A.waitForSelector('[data-testid=comment-body]');

await B.goto(postUrl);
await B.waitForSelector('[data-testid=comment-author]');
check((await menuItems(B, B.locator('.post app-item-menu button[aria-haspopup=menu]').first())).join() === 'Report', "B gets only Report on A's post");
check((await menusOffering(B, '.comment-list', 'Delete')) === 0, "B is offered Delete on none of A's comments");
await B.fill('textarea[id^=comment-body-comment]', 'I would pick a novella.');
await B.click('button:has-text("Comment")');
await B.waitForFunction(() => document.querySelectorAll('[data-testid=comment-body]').length === 2);
const authors = await B.locator('[data-testid=comment-author]').allInnerTexts();
check(authors.includes(`u/${bob.name}`) && authors.includes(`u/${alice.name}`), `comments show ${authors.join(', ')}`);
check((await menusOffering(B, '.comment-list', 'Delete')) === 1, 'B is offered Delete on exactly one comment: her own');
await shot(B, '10b-thread-user-b', true);

step('5. Feed card shows u/alice and the menu only for A');
await A.goto(`${BASE}/c/${slug}`);
await A.waitForSelector('.post-card');
check((await A.locator('.post-card__meta').innerText()).includes(`u/${alice.name}`), 'feed card: u/alice');
check((await A.locator('.post-card app-item-menu').count()) === 1, 'feed card: A has the menu');
await A.click('.post-card app-item-menu button[aria-haspopup=menu]');
await shot(A, '10b-feed-card-menu', true);
await A.keyboard.press('Escape');
await B.goto(`${BASE}/c/${slug}`);
await B.waitForSelector('.post-card');
check((await menuItems(B, B.locator('.post-card app-item-menu button[aria-haspopup=menu]').first())).join() === 'Report', 'feed card: B gets only Report');

step('6. A deletes the post from the thread (confirm first)');
await A.goto(postUrl);
await A.waitForSelector('.post app-item-menu');
await A.click('.post app-item-menu button[aria-haspopup=menu]');
await A.click('[role=menuitem]:has-text("Delete")');
await A.waitForSelector('[role=dialog]');
await shot(A, '10b-delete-post-confirm');
await A.click('[role=dialog] button:has-text("Cancel")');
await A.locator('[role=dialog]').waitFor({ state: 'detached' });
check((await A.locator('.post__title').count()) === 1 && (await A.locator('[data-testid=post-body]').innerText()) !== '[deleted]', 'Cancel closes the dialog and deletes nothing');
await A.click('.post app-item-menu button[aria-haspopup=menu]');
await A.click('[role=menuitem]:has-text("Delete")');
await A.click('[role=dialog] button:has-text("Delete")');
await A.waitForURL(`${BASE}/c/${slug}`);
check(true, 'after deleting from the thread, back on the community feed');
await A.waitForSelector('[data-testid=empty-feed]');
check((await A.locator('.post-card').count()) === 0, 'the deleted post is gone from the feed');
await shot(A, '10b-feed-after-delete', true);

step('7. The thread of the deleted post: [deleted], B comment kept');
await B.goto(postUrl);
await B.waitForSelector('[data-testid=post-body]');
check((await B.locator('[data-testid=post-body]').innerText()) === '[deleted]', 'body = [deleted]');
check((await B.locator('[data-testid=post-author]').innerText()) === '[deleted]', 'author = [deleted]');
check((await B.locator('h1').innerText()).includes('What are we reading'), 'title is kept');
check((await B.locator('.post app-vote-buttons').count()) === 0, 'no vote buttons on the deleted post');
const bodies = await B.locator('[data-testid=comment-body]').allInnerTexts();
check(bodies.includes('I would pick a novella.') && bodies.includes('My vote: something short and sharp.'), "both comments are still readable (A's comment is not deleted with the post)");
check((await B.locator('app-comment-form').count()) === 0, 'no comment box on a deleted post');
await shot(B, '10b-thread-post-deleted', true);

step('8. B deletes her own comment: [deleted] in place, scroll kept, no vote/reply there');
await B.setViewportSize({ width: 980, height: 400 });
await B.click('.comment:has-text("I would pick a novella") app-item-menu button[aria-haspopup=menu]');
await B.click('[role=menuitem]:has-text("Delete")');
await B.waitForSelector('[role=dialog]');
await B.evaluate(() => window.scrollTo(0, 60));
const y0 = await B.evaluate(() => window.scrollY);
await B.click('[role=dialog] button:has-text("Delete")');
await B.waitForFunction(() => document.querySelectorAll('[data-testid=comment-body]').length === 2 && [...document.querySelectorAll('[data-testid=comment-body]')].some((e) => e.textContent.trim() === '[deleted]'));
check((await menusOffering(B, '.comment-list', 'Delete')) === 0, 'Delete is no longer offered once her comment is deleted');
check((await B.evaluate(() => window.scrollY)) === y0 && y0 > 0, `scroll position kept (${y0})`);
const delAuthors = await B.locator('[data-testid=comment-author]').allInnerTexts();
check(delAuthors.includes('[deleted]') && delAuthors.includes(`u/${alice.name}`), `authors now: ${delAuthors.join(', ')}`);
await B.setViewportSize({ width: 980, height: 760 });
await shot(B, '10b-thread-comment-deleted', true);

step('9. A deletes the community: type-the-name confirmation');
await A.goto(`${BASE}/c/${slug}/admin`);
await A.waitForSelector('[data-testid=delete-community]');
await A.click('[data-testid=delete-community]');
await A.waitForSelector('[role=dialog] input');
const confirmButton = A.locator('[role=dialog] button.btn--danger');
check(await confirmButton.isDisabled(), 'confirm is disabled until the name is typed');
await A.fill('[role=dialog] input', COMMUNITY_NAME.toLowerCase());
check(await confirmButton.isDisabled(), 'still disabled for the wrong case');
await A.fill('[role=dialog] input', COMMUNITY_NAME);
check(await confirmButton.isEnabled(), 'enabled once the exact name is typed');
await shot(A, '10b-delete-community-confirm');
await confirmButton.click();
await A.waitForURL(`${BASE}/communities`);
await A.waitForSelector('.community-list__item');
const listed = await A.locator('.community-list__name').allInnerTexts();
check(!listed.includes(COMMUNITY_NAME) && listed.includes('Java'), 'gone from the list; seeded ones remain');
await shot(A, '10b-community-list-after-delete');

step('10. Feed and thread of the deleted community are not-found');
await A.goto(`${BASE}/c/${slug}`);
await A.waitForSelector('h1:has-text("Page not found")');
check((await A.locator('h1').innerText()) === 'Page not found', 'feed -> not-found page');
await shot(A, '10b-community-not-found');
await B.goto(postUrl);
await B.waitForSelector('h1:has-text("Page not found")');
check((await B.locator('h1').innerText()) === 'Page not found', 'thread -> not-found page');
await B.goto(`${BASE}/create-community`);
await B.fill('#community-slug', slug);
await B.fill('#community-name', 'Again');
await B.click('button[type=submit]');
await B.waitForFunction(() => document.querySelector('.field__error')?.textContent.includes('already taken'));
check(true, 'the deleted slug stays reserved (409)');

await A.context().close();
await B.context().close();
}
