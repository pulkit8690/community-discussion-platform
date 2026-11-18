// P5 design screenshots: sets up demo data through the API, then photographs the app (docs/screenshots/p5-design).
// Usage: BASE=http://localhost:4200 node p5-shots.mjs <shot names...>   (no names = all)
// The demo data is created once and remembered in e2e/.p5-state.json (gitignored), so later runs reuse it.
import { chromium } from 'playwright-core';
import { mkdirSync, writeFileSync, readFileSync, existsSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { BASE, API, chromePath } from './lib.mjs';

const OUT = process.env.SHOTS || fileURLToPath(new URL('../docs/screenshots/p5-design', import.meta.url));
const STATE = process.env.P5_STATE || fileURLToPath(new URL('./.p5-state.json', import.meta.url));
mkdirSync(OUT, { recursive: true });

async function call(method, token, path, body) {
  const r = await fetch(`${API}${path}`, {
    method,
    headers: { ...(token ? { Authorization: `Bearer ${token}` } : {}), ...(body ? { 'Content-Type': 'application/json' } : {}) },
    body: body ? JSON.stringify(body) : undefined,
  });
  const t = await r.text();
  return { status: r.status, json: t ? JSON.parse(t) : null };
}

async function setup() {
  if (existsSync(STATE)) return JSON.parse(readFileSync(STATE, 'utf8'));
  const run = Date.now().toString(36).slice(-5);
  const pw = 'correct horse battery';
  const mk = async (n) => {
    const u = { name: `${n}_${run}`, email: `${n}-${run}@example.com`, pw };
    await call('POST', null, '/api/auth/register', { email: u.email, username: u.name, password: pw });
    u.token = (await call('POST', null, '/api/auth/login', { email: u.email, password: pw })).json.accessToken;
    return u;
  };
  const owner = await mk('schen'), dan = await mk('dan'), marcus = await mk('marcus'), elena = await mk('elena');
  const pub = `frontend_${run}`, priv = `systems_${run}`, locked = `webperf_${run}`;
  await call('POST', owner.token, '/api/communities', { slug: pub, name: 'Frontend Developers', description: 'The premier open workspace for web engineers, frontend architects, and framework authors discussing performance, modern UI stacks, and standards.', visibility: 'PUBLIC' });
  await call('POST', owner.token, '/api/communities', { slug: priv, name: 'System Design', description: 'Private room for architecture reviews.', visibility: 'PRIVATE' });
  await call('POST', dan.token, '/api/communities', { slug: locked, name: 'Web Performance', description: 'Budgets, metrics and field data.', visibility: 'PRIVATE' });
  for (const u of [dan, marcus, elena]) await call('PUT', u.token, `/api/communities/${pub}/membership`);
  await call('PUT', marcus.token, `/api/communities/${priv}/membership`); // a pending join request for the admin screen
  await call('PUT', elena.token, `/api/communities/${priv}/membership`);
  await call('PUT', owner.token, `/api/communities/${locked}/membership`); // the owner is pending in someone else's private community
  const long = (t) => `${t} We have been running this in production for a while and the numbers are consistent across devices. Here is the longer write-up with the benchmark setup, the raw results and the caveats we found along the way, so you can reproduce it yourself.`;
  const posts = [
    [dan, 'RFC & Roadmap: Preparing your codebases for React Server Components in Next.js 15 & Remix', long('With async request APIs and static generation defaults changing across leading meta-frameworks, here is the architectural impact.')],
    [elena, 'Angular Signals vs React Compiler: Benchmarking reactivity overhead in 50,000 DOM nodes', long('We built identical virtualized canvas-rendered data grids in Angular 18 and React 19.')],
    [marcus, 'Container queries in a design system migration: what broke and what got simpler', long('We moved forty components from viewport breakpoints to container queries and tracked the layout regressions.')],
    [owner, 'Spring Boot 4 Milestone 1 introduces Native AOT for full-stack SSR endpoints', long('Testing out Spring Boot 4 early milestone binaries with GraalVM. Cold start times dropped from 1.8s down to 34ms.')],
    [dan, 'This one will be deleted by its author', 'Short body.'],
    [elena, 'Removed by a moderator for spam', 'Buy my course!'],
  ];
  const ids = [];
  for (const [u, title, body] of posts) ids.push((await call('POST', u.token, `/api/communities/${pub}/posts`, { title, body })).json.id);
  const votes = [[0, [owner, marcus, elena]], [1, [owner, dan, marcus]], [2, [owner, dan]], [3, [dan]]];
  for (const [i, who] of votes) for (const u of who) await call('PUT', u.token, `/api/posts/${ids[i]}/vote`, { value: 1 });
  const c1 = (await call('POST', elena.token, `/api/posts/${ids[0]}/comments`, { body: 'The real cognitive hurdle is not async headers, it is managing serialization payload sizes across deeply nested client trees. If your server actions return raw ORM entities, the flight parser will choke on massive inline script buffers.' })).json.id;
  await call('POST', marcus.token, `/api/comments/${c1}/replies`, { body: 'We tested this exact pattern in production and saw a 40% drop in TTI on slower mobile links. Stripping JSON DTOs before handing off is non-negotiable.' });
  await call('POST', owner.token, `/api/comments/${c1}/replies`, { body: 'I benchmarked the cache-life directive against stale-while-revalidate headers in Redis; sharing telemetry soon.' });
  const c2 = (await call('POST', marcus.token, `/api/posts/${ids[0]}/comments`, { body: 'This comment will be deleted by its author.' })).json.id;
  const c3 = (await call('POST', elena.token, `/api/posts/${ids[0]}/comments`, { body: 'If you are evaluating the Remix Vite plugin ecosystem alongside this, note that server modules use an explicit .server.ts suffix.' })).json.id;
  await call('PUT', dan.token, `/api/comments/${c1}/vote`, { value: 1 });
  await call('PUT', owner.token, `/api/posts/${ids[1]}/save`);
  await call('PUT', owner.token, `/api/comments/${c3}/save`);
  await call('DELETE', marcus.token, `/api/comments/${c2}`);
  await call('DELETE', dan.token, `/api/posts/${ids[4]}`);
  await call('POST', owner.token, `/api/posts/${ids[5]}/remove`);
  const state = { run, pub, priv, locked, ids, owner, dan, marcus, elena, c1 };
  writeFileSync(STATE, JSON.stringify(state, null, 2));
  return state;
}

const want = process.argv.slice(2);
const wanted = (n) => want.length === 0 || want.includes(n);

const S = await setup();
const browser = await chromium.launch({ executablePath: chromePath(), headless: true });
async function as(user, viewport, fn) {
  const ctx = await browser.newContext({ viewport });
  if (user) await ctx.addInitScript(([k, t]) => localStorage.setItem(k, t), ['cdp.token', user.token]);
  const page = await ctx.newPage();
  page.on('pageerror', (e) => console.log('[pageerror]', e.message));
  await fn(page);
  await ctx.close();
}
const shot = (page, name, full = false) => page.screenshot({ path: `${OUT}/${name}.png`, fullPage: full });
const settle = async (page) => {
  await page.waitForLoadState('networkidle');
  await page.waitForTimeout(300);
};

if (wanted('home')) {
  await as(S.owner, { width: 1280, height: 900 }, async (p) => {
    await p.goto(`${BASE}/`);
    await settle(p);
    await shot(p, '01-home-feed', true);
  });
}
if (wanted('home-400')) {
  await as(S.owner, { width: 400, height: 800 }, async (p) => {
    await p.goto(`${BASE}/`);
    await settle(p);
    await shot(p, '02-home-feed-400', true);
    await p.click('.menu-button');
    await p.waitForTimeout(200);
    await shot(p, '03-home-drawer-400');
  });
}
if (wanted('community')) {
  await as(S.owner, { width: 1280, height: 900 }, async (p) => {
    await p.goto(`${BASE}/c/${S.pub}`);
    await settle(p);
    await shot(p, '04-community-page', true);
  });
  await as(S.dan, { width: 1280, height: 700 }, async (p) => {
    await p.goto(`${BASE}/c/${S.priv}`);
    await p.waitForSelector('[data-testid=locked-community]');
    await settle(p);
    await shot(p, '05-community-locked');
  });
  await as(S.owner, { width: 1280, height: 700 }, async (p) => {
    await p.goto(`${BASE}/c/${S.locked}`);
    await p.waitForSelector('[data-testid=pending-note]');
    await settle(p);
    await shot(p, '06-community-pending');
  });
}
if (wanted('thread')) {
  await as(S.owner, { width: 1280, height: 900 }, async (p) => {
    await p.goto(`${BASE}/posts/${S.ids[0]}`);
    await p.waitForSelector('.comment');
    await settle(p);
    await shot(p, '07-post-thread', true);
    await p.goto(`${BASE}/posts/${S.ids[5]}`);
    await p.waitForSelector('[data-testid=post-body]');
    await settle(p);
    await shot(p, '08-thread-removed-post');
  });
}
if (wanted('admin')) {
  await as(S.owner, { width: 1280, height: 800 }, async (p) => {
    await p.goto(`${BASE}/c/${S.priv}/admin`);
    await p.waitForSelector('#tab-requests');
    await p.click('#tab-requests');
    await p.waitForSelector('[data-testid=join-requests]');
    await settle(p);
    await shot(p, '09-admin-join-requests');
    await p.click('#tab-members');
    await p.waitForSelector('[data-testid=members-table]');
    await settle(p);
    await shot(p, '10-admin-members');
    await p.goto(`${BASE}/c/${S.pub}/admin`);
    await p.waitForSelector('#tab-members');
    await settle(p);
    await shot(p, '11-admin-members-roles-and-danger', true);
  });
}
if (wanted('saved')) {
  await as(S.owner, { width: 1280, height: 800 }, async (p) => {
    await p.goto(`${BASE}/saved`);
    await p.waitForSelector('[data-testid=saved-list]');
    await settle(p);
    await shot(p, '12-saved');
    await p.goto(`${BASE}/u/${S.owner.name}`);
    await p.waitForSelector('[data-testid=total-karma]');
    await settle(p);
    await shot(p, '13-profile');
    await p.goto(`${BASE}/communities`);
    await p.waitForSelector('.community-list');
    await settle(p);
    await shot(p, '14-communities');
    await p.goto(`${BASE}/create-community`);
    await settle(p);
    await shot(p, '15-create-community');
  });
  await as(null, { width: 1280, height: 700 }, async (p) => {
    await p.goto(`${BASE}/login`);
    await settle(p);
    await shot(p, '16-login');
  });
}
if (wanted('overflow-400')) {
  // no page may scroll sideways at 400px
  await as(S.owner, { width: 400, height: 800 }, async (p) => {
    const pages = ['/', '/popular', '/communities', '/saved', `/u/${S.owner.name}`, `/c/${S.pub}`, `/c/${S.pub}/admin`, `/c/${S.priv}/admin`, `/posts/${S.ids[0]}`, `/c/${S.locked}`, '/create-community', `/search?q=react`];
    for (const path of pages) {
      await p.goto(`${BASE}${path}`);
      await settle(p);
      const over = await p.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
      console.log(over > 0 ? `OVERFLOW ${over}px` : 'ok          ', path);
    }
    await p.goto(`${BASE}/c/${S.pub}`);
    await settle(p);
    await shot(p, '17-community-400', true);
    await p.goto(`${BASE}/posts/${S.ids[0]}`);
    await settle(p);
    await shot(p, '18-thread-400', true);
    await p.goto(`${BASE}/c/${S.priv}/admin`);
    await p.click('#tab-requests');
    await settle(p);
    await shot(p, '19-admin-400', true);
  });
}
await browser.close();
console.log('done ->', OUT);
