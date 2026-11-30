// Kịch bản luồng chứng từ mẫu: lập (POST) -> gửi duyệt (POST) -> duyệt (POST + If-Match) ở /api/test/vouchers, RATE chứng từ mỗi giây
// (mặc định 5), chia đều cho các tenant. Cần ứng dụng đo tải (PerfApplication, perf/k6/README.md): chứng từ mẫu không có ở lõi thường.
// Mỗi POST mang Idempotency-Key riêng của lần lặp; duyệt mang If-Match là ETag của lần gửi duyệt. Người lập khác người duyệt (tenant A:
// sales.a lập, salesmgr.a duyệt; tenant B: sales.b lập, admin.b duyệt). Worker cùng JVM ghi sổ chứng từ sau khi duyệt (không đo ở đây).
// Ngưỡng của cổng M6: lỗi dưới 0,1 % và p95 dưới 300 ms cho từng bước. Chạy: perf/k6/run.sh voucher-flow
import http from 'k6/http';
import exec from 'k6/execution';
import { check } from 'k6';
import { acquireTokens, tokenFor, TENANT_USERS } from './lib/auth.js';
import {
  BASE_URL,
  DURATION,
  RATE,
  PRE_ALLOCATED_VUS,
  MAX_VUS,
  TENANTS,
  P95_MS,
  MAX_ERROR_RATE,
} from './lib/config.js';

const VOUCHERS = `${BASE_URL}/api/test/vouchers`;

export const voucherThresholds = {
  http_req_failed: [`rate<${MAX_ERROR_RATE}`],
  'http_req_duration{name:voucher_create}': [`p(95)<${P95_MS}`],
  'http_req_duration{name:voucher_submit}': [`p(95)<${P95_MS}`],
  'http_req_duration{name:voucher_approve}': [`p(95)<${P95_MS}`],
  checks: ['rate>0.999'],
  // constant-arrival-rate bỏ vòng lặp khi hết VU (maxVUs) để giữ tốc độ: lúc đó lõi chậm tới mức tải thật thấp hơn RATE đã khai và mọi
  // ngưỡng độ trễ ở trên đo một bài tải nhẹ hơn dự định. Cổng yêu cầu không bỏ vòng nào (count==0): tăng MAX_VUS nếu k6 báo bỏ vòng.
  dropped_iterations: ['count==0'],
};

export const voucherScenario = {
  executor: 'constant-arrival-rate',
  rate: RATE,
  timeUnit: '1s',
  duration: DURATION,
  preAllocatedVUs: PRE_ALLOCATED_VUS,
  maxVUs: MAX_VUS,
  exec: 'voucherFlow',
};

export const options = {
  scenarios: { vouchers: voucherScenario },
  thresholds: voucherThresholds,
};

export function voucherUsers(tenants) {
  return tenants.flatMap((tenant) => [TENANT_USERS[tenant].creator, TENANT_USERS[tenant].approver]);
}

export function setup() {
  // runId của lần chạy: ghép vào Idempotency-Key và mã chứng từ để hai lần chạy liên tiếp không đụng nhau (khóa giữ 24 giờ).
  return { runId: Date.now().toString(36), tokens: acquireTokens(voucherUsers(TENANTS)) };
}

// Tìm header không phân biệt hoa thường: k6 chuẩn hóa tên header (ETag -> Etag).
function header(response, name) {
  const wanted = name.toLowerCase();
  for (const key of Object.keys(response.headers)) {
    if (key.toLowerCase() === wanted) {
      return response.headers[key];
    }
  }
  return undefined;
}

function postJson(url, body, token, key, name, extraHeaders) {
  return http.post(url, body, {
    headers: Object.assign(
      {
        Authorization: `Bearer ${token}`,
        'Content-Type': 'application/json',
        // 1-128 ký tự [A-Za-z0-9._:-]; theo lần lặp và bước nên duy nhất trong cả bài đo.
        'Idempotency-Key': key,
      },
      extraHeaders || {},
    ),
    tags: { name },
  });
}

export function voucherFlow(data) {
  const iteration = exec.scenario.iterationInTest;
  const tenant = TENANTS[iteration % TENANTS.length];
  const creator = tokenFor(TENANT_USERS[tenant].creator, data.tokens);
  const approver = tokenFor(TENANT_USERS[tenant].approver, data.tokens);
  const keyBase = `${data.runId}-${iteration}`;

  // Mã chứng từ tối đa 30 ký tự.
  const created = postJson(
    VOUCHERS,
    JSON.stringify({ code: `P${data.runId}-${iteration}`, amount: '1500000' }),
    creator,
    `${keyBase}-create`,
    'voucher_create',
  );
  if (
    !check(created, {
      'create: 201': (r) => r.status === 201,
      'create: có ETag': (r) => header(r, 'ETag') !== undefined,
    })
  ) {
    return;
  }
  const id = created.json('id');

  const submitted = postJson(`${VOUCHERS}/${id}/submit`, '{}', creator, `${keyBase}-submit`, 'voucher_submit');
  if (
    !check(submitted, {
      'submit: 200': (r) => r.status === 200,
      'submit: có ETag': (r) => header(r, 'ETag') !== undefined,
    })
  ) {
    return;
  }

  // If-Match của duyệt là ETag của lần gửi duyệt (nguyên chuỗi, kể cả dấu nháy).
  const approved = postJson(`${VOUCHERS}/${id}/approve`, '{}', approver, `${keyBase}-approve`, 'voucher_approve', {
    'If-Match': header(submitted, 'ETag'),
  });
  check(approved, {
    'approve: 200': (r) => r.status === 200,
    'approve: APPROVED và có số chứng từ': (r) => r.status === 200 && r.json('status') === 'APPROVED' && !!r.json('docNo'),
  });
}

export default voucherFlow;
