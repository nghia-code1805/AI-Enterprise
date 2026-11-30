// Kịch bản /api/updates: VUS người dùng (mặc định 500), mỗi người hỏi GET /api/updates?since=<version cuối> rồi nghỉ 15 giây, đúng như
// giao diện (ADR 0007). Không cần chứng từ mẫu: chỉ chạy trên lõi thường (kể cả ảnh Docker), kiểm xác thực + tenant + database.
// Ngưỡng của cổng M6: lỗi dưới 0,1 % và p95 dưới 300 ms. Chạy: perf/k6/run.sh updates
import http from 'k6/http';
import { check, sleep } from 'k6';
import { acquireTokens, tokenFor, TENANT_USERS } from './lib/auth.js';
import {
  BASE_URL,
  DURATION,
  VUS,
  TENANTS,
  POLL_INTERVAL_SECONDS,
  P95_MS,
  MAX_ERROR_RATE,
} from './lib/config.js';

export const updatesThresholds = {
  http_req_failed: [`rate<${MAX_ERROR_RATE}`],
  'http_req_duration{name:updates}': [`p(95)<${P95_MS}`],
  checks: ['rate>0.999'],
};

export const updatesScenario = {
  executor: 'constant-vus',
  vus: VUS,
  duration: DURATION,
  exec: 'updatesPoll',
};

export const options = {
  scenarios: { updates: updatesScenario },
  thresholds: updatesThresholds,
};

// Người dùng hỏi, chia đều cho các tenant: VU số i thuộc tenant TENANTS[i mod số tenant], rồi lần lượt qua người dùng của tenant đó.
export function pollersFor(tenants) {
  return tenants.flatMap((tenant) => TENANT_USERS[tenant].pollers);
}

export function setup() {
  return { tokens: acquireTokens(pollersFor(TENANTS)) };
}

function userOfThisVu() {
  const tenant = TENANTS[(__VU - 1) % TENANTS.length];
  const pollers = TENANT_USERS[tenant].pollers;
  return pollers[Math.floor((__VU - 1) / TENANTS.length) % pollers.length];
}

// Phiên bản cuối của VU này (chuỗi số thập phân, giữ nguyên chuỗi như giao diện).
let lastVersion = null;

function poll(tokens, username) {
  const url = lastVersion === null ? `${BASE_URL}/api/updates` : `${BASE_URL}/api/updates?since=${lastVersion}`;
  const response = http.get(url, {
    headers: { Authorization: `Bearer ${tokenFor(username, tokens)}` },
    tags: { name: 'updates' },
  });
  const ok = check(response, {
    'updates: 200': (r) => r.status === 200,
    'updates: có version': (r) => r.status === 200 && typeof r.json('version') === 'string',
  });
  if (!ok) {
    return false;
  }
  // reset = true: phiên bản đã bị dọn; giao diện tải lại rồi hỏi tiếp từ version trả về, nên k6 chỉ cần nhận version.
  lastVersion = response.json('version');
  // hasMore = true: còn thay đổi, giao diện hỏi tiếp ngay chứ không chờ 15 giây.
  return response.json('hasMore') === true;
}

export function updatesPoll(data) {
  if (__ITER === 0) {
    // Lệch pha ngẫu nhiên 0-15 giây ở vòng đầu: 500 VU không đồng loạt gõ cửa cùng một giây.
    sleep(Math.random() * POLL_INTERVAL_SECONDS);
  }
  const username = userOfThisVu();
  for (let page = 0; page < 5; page++) {
    if (!poll(data.tokens, username)) {
      break;
    }
  }
  sleep(POLL_INTERVAL_SECONDS);
}

export default updatesPoll;
