// Flow: the AI "Summary" card on /search, with a STUBBED model reply (page.route fulfils /api/search/answer, so no key, no
// network and no LLM is involved; the normal search results are the real ones). Proves: skeleton while writing, the card
// with the AI badge, clickable [1] [2] markers, the Sources list, the "check the sources" note, the friendly empty state,
// no card (and no error) when the summary fails or is rate limited, the results never wait for it, the summary is asked for
// on submit only (never per keystroke), and its request is cancelled when you leave the page.
import { check, step, newUser, shot, BASE, API } from '../lib.mjs';

export const name = 'answer';

// A query with many real hits (the stub's sources are real posts, so the links open real threads). Not 'how do I cache a feed':
// since the demo posts exist it returns a single hit, which cannot give two sources.
const q = 'my sql query takes forever';
const ANSWER_URL = '**/api/search/answer?*';

/** Real posts from the real search, so the stubbed sources link to threads that exist. */
async function realSources(count) {
  const res = await fetch(`${API}/api/search?q=${encodeURIComponent(q)}`);
  const { results } = await res.json();
  return results.slice(0, count).map((r, i) => ({
    n: i + 1, postId: r.id, title: r.title, communitySlug: r.communitySlug, authorName: r.authorName, createdAt: r.createdAt,
  }));
}

const json = (body, status = 200) => ({ status, contentType: 'application/json', body: JSON.stringify(body) });

export async function run(browser) {
  const page = await newUser(browser);
  const sources = await realSources(2);
  check(sources.length === 2, 'the real search gave two posts to cite');
  const answered = {
    status: 'ANSWERED',
    answer: `Add a composite index so the planner can use a range scan instead of a full scan [1]. Read the execution plan to confirm it [2][1]. Not a source [9].`,
    sources, cached: false, model: 'stubbed-model',
  };

  step('1. A slow summary: skeleton first, the results do not wait, then the card');
  let answerRequests = 0;
  await page.route(ANSWER_URL, async (route) => {
    answerRequests++;
    await new Promise((r) => setTimeout(r, 1500));
    await route.fulfill(json(answered));
  });
  await page.goto(`${BASE}/search?q=${encodeURIComponent(q)}`);
  await page.waitForSelector('[data-testid=answer-skeleton]', { timeout: 5000 });
  check(true, 'skeleton is visible while the summary is written');
  await page.waitForSelector('[data-testid=search-count]', { timeout: 15000 });
  check((await page.locator('[data-testid=answer-card]').count()) === 0, 'the normal results are already there while the summary is still pending');
  check((await page.locator('[data-testid=served-by]').innerText()).trim() === 'semantic', 'the semantic badge is unchanged');
  await page.waitForSelector('[data-testid=answer-card]', { timeout: 10000 });
  check((await page.locator('[data-testid=answer-badge]').innerText()).trim() === 'AI', 'the card has the small AI badge');
  check((await page.locator('[data-testid=answer-skeleton]').count()) === 0, 'the skeleton is gone');
  const text = await page.locator('[data-testid=answer-text]').innerText();
  check(text.includes('composite index') && text.includes('Not a source [9].'), 'the answer text is shown, an unknown [9] stays plain text');
  check((await page.locator('[data-testid=answer-cite]').count()) === 3, 'the [1] [2] [1] markers are links');
  check((await page.locator('[data-testid=answer-source]').count()) === 2, 'two sources are listed');
  const first = page.locator('[data-testid=answer-source]').first();
  check((await first.innerText()).includes(`c/${sources[0].communitySlug}`) && (await first.innerText()).includes(sources[0].title) && (await first.innerText()).includes(`u/${sources[0].authorName}`),
    'a source shows its community chip, title and author');
  check((await page.locator('[data-testid=answer-note]').innerText()).includes('AI-generated, check the sources'), 'the "check the sources" note is there');
  check((await page.locator('.result').count()) > 0 && (await page.locator('.result__title a').count()) > 0, 'the existing result markup (.result, .result__title a) is untouched');
  check(answerRequests === 1, 'exactly one summary request for the submitted search');
  await shot(page, 'search-answer');

  step('2. A marker highlights its source; a source opens its thread');
  await page.locator('[data-testid=answer-cite]').nth(1).click();
  check(await page.locator('[data-testid=answer-source]').nth(1).evaluate((el) => el.classList.contains('source--active')), 'clicking [2] highlights source 2');
  await page.locator('[data-testid=answer-source] a.source__title').first().click();
  await page.waitForURL(/\/posts\/\d+$/);
  check(new URL(page.url()).pathname === `/posts/${sources[0].postId}`, 'the source title opens the post it was built from');

  step('3. Typing in the box asks for nothing; only a submitted search does');
  await page.unroute(ANSWER_URL);
  let typed = 0;
  await page.route(ANSWER_URL, async (route) => { typed++; await route.fulfill(json(answered)); });
  await page.goto(`${BASE}/`);
  const box = page.locator('input[type=search]');
  await box.pressSequentially(q, { delay: 30 });
  await page.waitForTimeout(500);
  check(typed === 0, 'no summary request while typing');
  await box.press('Enter');
  await page.waitForURL(/\/search\?q=/);
  await page.waitForSelector('[data-testid=answer-card]');
  check(typed === 1, 'one summary request after Enter');

  step('4. Leaving the page cancels a summary that is still being written');
  await page.unroute(ANSWER_URL);
  let aborted = false;
  page.on('requestfailed', (r) => { if (r.url().includes('/api/search/answer')) aborted = true; });
  await page.route(ANSWER_URL, async (route) => { await new Promise((r) => setTimeout(r, 6000)); await route.fulfill(json(answered)).catch(() => {}); });
  await page.goto(`${BASE}/search?q=${encodeURIComponent('slow summary question')}`);
  await page.waitForSelector('[data-testid=answer-skeleton]');
  await page.locator('a', { hasText: 'Threadly' }).first().click().catch(() => page.goto(`${BASE}/`));
  await page.waitForTimeout(800);
  check(aborted, 'the in-flight summary request was cancelled on navigation');

  step('5. No relevant posts: a friendly empty state, results still shown');
  await page.unroute(ANSWER_URL);
  await page.route(ANSWER_URL, (route) => route.fulfill(json({ status: 'NO_ANSWER', answer: null, sources: [], cached: false, model: 'stubbed-model' })));
  await page.goto(`${BASE}/search?q=${encodeURIComponent(q)}`);
  await page.waitForSelector('[data-testid=answer-empty]');
  check((await page.locator('[data-testid=answer-empty]').innerText()).includes('do not clearly answer'), 'the empty state explains itself');
  await page.waitForSelector('[data-testid=search-count]'); // the stub answers instantly; the real results may still be loading
  check((await page.locator('.result').count()) > 0, 'the results are still listed');
  await shot(page, 'search-answer-empty');

  step('6. A failing, rate-limited or switched-off summary: no card, no error, results intact');
  for (const [label, response] of [
    ['UNAVAILABLE', json({ status: 'UNAVAILABLE', answer: null, sources: [], cached: false, model: null })],
    ['DISABLED', json({ status: 'DISABLED', answer: null, sources: [], cached: false, model: null })],
    ['429', { status: 429, headers: { 'Retry-After': '30' }, contentType: 'application/problem+json', body: JSON.stringify({ title: 'Rate limited', status: 429 }) }],
    ['500', json({ title: 'boom' }, 500)],
  ]) {
    await page.unroute(ANSWER_URL);
    await page.route(ANSWER_URL, (route) => route.fulfill(response));
    await page.goto(`${BASE}/search?q=${encodeURIComponent(q)}`);
    await page.waitForSelector('[data-testid=search-count]');
    await page.waitForTimeout(400);
    const cards = await page.locator('[data-testid=answer-card], [data-testid=answer-empty], [data-testid=answer-skeleton]').count();
    check(cards === 0 && (await page.locator('[role=alert]').count()) === 0 && (await page.locator('.result').count()) > 0,
      `${label}: no card, no error, results shown`);
  }

  step('7. The summary request failing at the network level changes nothing');
  await page.unroute(ANSWER_URL);
  await page.route(ANSWER_URL, (route) => route.abort('failed'));
  await page.goto(`${BASE}/search?q=${encodeURIComponent(q)}`);
  await page.waitForSelector('[data-testid=search-count]');
  await page.waitForTimeout(400);
  check((await page.locator('[role=alert]').count()) === 0 && (await page.locator('.result').count()) > 0, 'network failure: results shown, no error');
  await page.context().close();
}
