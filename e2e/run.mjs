// Runs the end-to-end flows in a real Chrome (playwright-core). Needs the whole stack up and seeded:
//   docker compose --profile full up --build -d --wait && scripts/seed.sh
//   cd e2e && npm install && node run.mjs                   (BASE=http://localhost:8081 by default)
// Optional: FLOWS=search,deletes   QDRANT_CONTAINER=<name>  (lets the search flow stop Qdrant to show the keyword fallback)
import { chromium } from 'playwright-core';
import { chromePath, failures } from './lib.mjs';

const ALL = ['deletes', 'search', 'answer', 'p4-4', 'p4-5', 'p4-5b'];
const wanted = (process.env.FLOWS || ALL.join(',')).split(',').map((s) => s.trim()).filter(Boolean);

const browser = await chromium.launch({ executablePath: chromePath(), headless: true });
for (const name of wanted) {
  const flow = await import(`./flows/${name}.mjs`);
  console.log(`\n######## flow: ${flow.name}`);
  await flow.run(browser);
}
await browser.close();
const { failures: total } = await import('./lib.mjs');
console.log(`\n${total === 0 ? 'E2E PASSED' : `E2E FAILED: ${total} check(s)`}`);
process.exit(total === 0 ? 0 : 1);
