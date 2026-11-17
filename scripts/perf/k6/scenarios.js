// k6 scenarios for the NFR table (README, "Measured performance"). One scenario per run, chosen with  -e SCENARIO=<name>:
//
//   feed_hit    first page of a community feed, size 20  (served from Redis after the first request)
//   feed_miss   the same query with size=19, which is never cached, so EVERY request runs the ranking SQL (a cache miss)
//   thread      GET /api/posts/{id}, anonymous
//   search      GET /api/search?q=...  (embedding + Qdrant + MySQL hydration; the ONNX model runs in the API JVM)
//
// BASE_URL defaults to http://localhost:8080; RATE (requests per second) and DURATION override each scenario default.
import http from 'k6/http';
import { check } from 'k6';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const SCENARIO = __ENV.SCENARIO || 'feed_hit';
const COMMUNITY = __ENV.COMMUNITY || 'databases';

const PLAN = {
  // name: [requests per second, p95 target in ms]
  feed_hit: [50, 200],
  feed_miss: [20, 200],
  thread: [50, 200],
  search: [5, 2000],
};
const [defaultRate, p95Target] = PLAN[SCENARIO];

export const options = {
  scenarios: {
    [SCENARIO]: {
      executor: 'constant-arrival-rate',
      rate: Number(__ENV.RATE || defaultRate),
      timeUnit: '1s',
      duration: __ENV.DURATION || '30s',
      preAllocatedVUs: 20,
      maxVUs: 60,
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.01'],
    http_req_duration: [`p(95)<${p95Target}`],
  },
  summaryTrendStats: ['avg', 'med', 'p(90)', 'p(95)', 'max'],
};

const QUERIES = [
  'how do I cache a feed', 'what happens when a dependency keeps failing', 'my sql query takes forever',
  'stop two users from double counting a vote', 'messages published twice after a crash', 'lightweight threads for blocking io',
  'how do I secure an endpoint with a token', 'reduce long pauses from the garbage collector', 'tests that use a real database',
  'what to do when the embedding service is unavailable',
];

// runs once: finds real post ids to read and warms the feed cache so "hit" really is a hit
export function setup() {
  const feed = http.get(`${BASE}/api/communities/${COMMUNITY}/feed?page=0&size=20`);
  if (feed.status !== 200) {
    throw new Error(`feed of ${COMMUNITY} answered ${feed.status}; seed the stack first (scripts/seed.sh)`);
  }
  const ids = feed.json('items').map((item) => item.id);
  if (ids.length === 0) {
    throw new Error('no posts in the feed; run scripts/seed.sh first');
  }
  return { ids };
}

export default function (data) {
  let response;
  if (SCENARIO === 'feed_hit') {
    response = http.get(`${BASE}/api/communities/${COMMUNITY}/feed?page=0&size=20`, { tags: { name: 'feed_hit' } });
  } else if (SCENARIO === 'feed_miss') {
    response = http.get(`${BASE}/api/communities/${COMMUNITY}/feed?page=0&size=19`, { tags: { name: 'feed_miss' } });
  } else if (SCENARIO === 'thread') {
    const id = data.ids[Math.floor(Math.random() * data.ids.length)];
    response = http.get(`${BASE}/api/posts/${id}`, { tags: { name: 'thread' } });
  } else {
    const q = QUERIES[Math.floor(Math.random() * QUERIES.length)];
    response = http.get(`${BASE}/api/search?q=${encodeURIComponent(q)}`, { tags: { name: 'search' } });
  }
  check(response, { 'status is 200': (r) => r.status === 200 });
}
