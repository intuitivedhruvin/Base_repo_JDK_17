// k6 load test: ramps to TARGET_VUS concurrent users browsing the store.
// Usage: k6 run -e BASE_URL=https://... -e TARGET_VUS=10000 loadtest/trebol.js
import http from 'k6/http';
import { check, sleep } from 'k6';
import { textSummary } from 'https://jslib.k6.io/k6-summary/0.1.0/index.js';

const BASE = __ENV.BASE_URL;
const TARGET = parseInt(__ENV.TARGET_VUS || '10000', 10);
const HOLD = __ENV.HOLD || '10m';

export const options = {
  scenarios: {
    browse: {
      executor: 'ramping-vus',
      startVUs: 0,
      stages: [
        { duration: '5m', target: TARGET }, // ramp up slowly so autoscaling can follow
        { duration: HOLD, target: TARGET }, // hold the peak
        { duration: '2m', target: 0 },      // ramp down
      ],
      gracefulRampDown: '30s',
    },
  },
  thresholds: {
    http_req_duration: ['p(95)<500'], // the POC target
    http_req_failed: ['rate<0.01'],
  },
  summaryTrendStats: ['avg', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
};

// Read-heavy mix, like real shoppers; writes would pollute shared demo data
const PAGES = [
  { w: 50, path: '/data/products' },
  { w: 20, path: '/data/product_categories' },
  { w: 15, path: '/public/about' },
  { w: 10, path: '/data/billing_types' },
  { w: 5, path: '/actuator/health/readiness' },
];
const TOTAL = PAGES.reduce((s, p) => s + p.w, 0);

function pick() {
  let r = Math.random() * TOTAL;
  for (const p of PAGES) {
    if ((r -= p.w) < 0) return p.path;
  }
  return PAGES[0].path;
}

export default function () {
  const path = pick();
  const res = http.get(`${BASE}${path}`, { tags: { name: path } });
  check(res, { 'status 200': (r) => r.status === 200 });
  sleep(1 + Math.random()); // think time between clicks
}

// Results go to stdout (the build log): a readable table, then raw JSON for the report
export function handleSummary(data) {
  return {
    stdout: textSummary(data, { indent: ' ', enableColors: false }) +
      '\n=====K6_SUMMARY_JSON=====\n' + JSON.stringify(data.metrics) + '\n',
  };
}
