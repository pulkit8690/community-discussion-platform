import { existsSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

/** The web app under test: the nginx container (http://localhost:8081) or `ng serve` (http://localhost:4200). */
export const BASE = process.env.BASE || 'http://localhost:8081';
/** The API, for seeding and for flows that call it directly. */
export const API = process.env.API || 'http://localhost:8080';
/** Screenshots land in docs/screenshots (override with SHOTS). */
export const SHOTS = process.env.SHOTS || fileURLToPath(new URL('../docs/screenshots', import.meta.url));

const CANDIDATES = [
  process.env.CHROME_PATH,
  'C:/Program Files/Google/Chrome/Application/chrome.exe',
  'C:/Program Files (x86)/Google/Chrome/Application/chrome.exe',
  '/usr/bin/google-chrome',
  '/usr/bin/google-chrome-stable',
  '/usr/bin/chromium',
  '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome',
].filter(Boolean);

export function chromePath() {
  const found = CANDIDATES.find((p) => existsSync(p));
  if (!found) {
    throw new Error('Chrome not found. Install it or set CHROME_PATH to the executable.');
  }
  return found;
}

export let failures = 0;
export function check(ok, what) {
  console.log(`   [${ok ? 'ok' : 'FAIL'}] ${what}`);
  if (!ok) failures++;
}
export function step(title) {
  console.log(`\n== ${title}`);
}

export async function newUser(browser) {
  const context = await browser.newContext({ viewport: { width: 980, height: 760 } });
  const page = await context.newPage();
  page.on('pageerror', (e) => console.log('   [pageerror]', e.message));
  return page;
}

export const shot = (page, name, fullPage = false) => page.screenshot({ path: `${SHOTS}/${name}.png`, fullPage });
