import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const RATE = parseInt(__ENV.RATE || '500');
const DURATION = __ENV.DURATION || '2m';
const CREATE_RATE = Math.max(1, Math.floor(RATE / 10));
const SEED_LINKS = 1000;

// Redirects are 302s and creates are 201s; both count as expected.
http.setResponseCallback(http.expectedStatuses(201, 302));

const createdOk = new Counter('creates_ok');
const redirectsOk = new Counter('redirects_ok');

export const options = {
  scenarios: {
    redirects: {
      executor: 'constant-arrival-rate',
      exec: 'redirect',
      rate: RATE,
      timeUnit: '1s',
      duration: DURATION,
      preAllocatedVUs: Math.max(50, Math.ceil(RATE / 10)),
      maxVUs: Math.max(200, RATE),
    },
    creates: {
      executor: 'constant-arrival-rate',
      exec: 'create',
      rate: CREATE_RATE,
      timeUnit: '1s',
      duration: DURATION,
      preAllocatedVUs: 20,
      maxVUs: Math.max(100, CREATE_RATE * 2),
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.01'],
    'http_req_duration{scenario:redirects}': ['p(99)<50'],
  },
  summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
};

const headers = { 'Content-Type': 'application/json' };

export function setup() {
  const codes = [];
  for (let i = 0; i < SEED_LINKS; i++) {
    const res = http.post(
      `${BASE_URL}/api/v1/links`,
      JSON.stringify({ url: `https://example.com/page/seed-${i}`, ttlDays: null }),
      { headers },
    );
    if (res.status !== 201) {
      throw new Error(`setup: create failed with status ${res.status}: ${res.body}`);
    }
    codes.push(res.json('code'));
  }
  return { codes };
}

export function redirect(data) {
  const code = data.codes[Math.floor(Math.random() * data.codes.length)];
  const res = http.get(`${BASE_URL}/${code}`, { redirects: 0 });
  if (check(res, { 'status is 302': (r) => r.status === 302 })) redirectsOk.add(1);
}

export function create() {
  const n = `${__VU}-${__ITER}-${Date.now()}`;
  const res = http.post(
    `${BASE_URL}/api/v1/links`,
    JSON.stringify({ url: `https://example.com/page/${n}`, ttlDays: null }),
    { headers },
  );
  if (check(res, { 'status is 201': (r) => r.status === 201 })) createdOk.add(1);
}
