// Flow: the search box and /search page. A paraphrase finds a post that does not contain the words; with Qdrant stopped
// the same search is served by the keyword fallback and says so; once Qdrant is back it is semantic again.
import { execSync } from 'node:child_process';
import { check, step, newUser, shot, BASE } from '../lib.mjs';

export const name = 'search';

const docker = (cmd) => execSync(`docker ${cmd}`, { stdio: 'pipe' }).toString();

export async function run(browser) {
  const page = await newUser(browser);
  const q = 'best pizza dough'; // the paraphrase fixture: its answer post never mentions pizza (not 'how do I cache a feed': the demo post for that question answers it directly)

  step('1. Search box in the header goes to /search?q=');
  await page.goto(`${BASE}/`);
  await page.fill('input[type=search]', q);
  await page.press('input[type=search]', 'Enter');
  await page.waitForURL(/\/search\?q=/);
  await page.waitForSelector('[data-testid=search-count]');
  check(new URL(page.url()).searchParams.get('q') === q, 'the query is in the URL');
  check((await page.inputValue('input[type=search]')) === q, 'the box keeps the query');
  check((await page.locator('[data-testid=served-by]').innerText()).trim() === 'semantic', 'served by semantic search');
  const titles = await page.locator('.result__title a').allInnerTexts();
  check(titles.some((t) => t.startsWith('Weekend break: sourdough')), 'a paraphrase finds the post that does not use the words: ' + titles.slice(0, 3).join(' | '));
  const bodies = (await page.locator('.result').allInnerTexts()).join(' ').toLowerCase();
  const stale = (await page.locator('.result', { hasText: 'Weekend break: sourdough' }).first().innerText()).toLowerCase();
  check(!stale.includes('pizza'), 'that result really does not mention "pizza"');
  await shot(page, 'search-semantic');

  step('2. A result opens its thread; an empty search shows the empty state');
  await page.locator('.result__title a', { hasText: 'Weekend break: sourdough' }).first().click();
  await page.waitForURL(/\/posts\/\d+$/);
  check((await page.locator('h1').innerText()).startsWith('Weekend break: sourdough'), 'the thread of the result');
  await page.goto(`${BASE}/search?q=${encodeURIComponent('zzzzqqqq')}`);
  await page.waitForSelector('[data-testid=search-count]');
  await shot(page, 'search-nonsense');

  step('3. Qdrant stopped: the keyword fallback serves, and says so');
  const container = process.env.QDRANT_CONTAINER;
  if (!container) {
    console.log('   (skipped: set QDRANT_CONTAINER to the Qdrant container name to run this part)');
  } else {
    docker(`pause ${container}`);
    try {
      await page.goto(`${BASE}/search?q=${encodeURIComponent('database index')}`);
      await page.waitForSelector('[data-testid=served-by]', { timeout: 20000 });
      check((await page.locator('[data-testid=served-by]').innerText()).trim() === 'keyword fallback', 'badge says "keyword fallback"');
      check((await page.locator('.result').count()) > 0, 'the fallback still returns results');
      await shot(page, 'search-fallback');
    } finally {
      docker(`unpause ${container}`);
    }
    await page.goto(`${BASE}/search?q=${encodeURIComponent(q)}`);
    await page.waitForSelector('[data-testid=served-by]');
    check((await page.locator('[data-testid=served-by]').innerText()).trim() === 'semantic', 'Qdrant back: semantic again');
  }
  await page.context().close();
}
