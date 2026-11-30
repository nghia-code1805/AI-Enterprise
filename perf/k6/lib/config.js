// Cấu hình dùng chung của các kịch bản k6, đọc từ biến môi trường (run.sh truyền vào bằng `-e`). Xem perf/k6/README.md.

function intEnv(name, fallback) {
  const raw = __ENV[name];
  if (raw === undefined || raw === '') {
    return fallback;
  }
  const value = parseInt(raw, 10);
  if (Number.isNaN(value) || value < 0) {
    throw new Error(`Biến môi trường ${name} phải là số nguyên không âm (nhận được: ${raw})`);
  }
  return value;
}

function strEnv(name, fallback) {
  const raw = __ENV[name];
  return raw === undefined || raw === '' ? fallback : raw;
}

// Địa chỉ lõi (cổng ứng dụng, không phải cổng quản lý) và Keycloak, nhìn từ bên trong container k6.
export const BASE_URL = strEnv('BASE_URL', 'http://host.docker.internal:8180').replace(/\/+$/, '');
export const KEYCLOAK_URL = strEnv('KEYCLOAK_URL', 'http://host.docker.internal:8280').replace(/\/+$/, '');
export const REALM = strEnv('KEYCLOAK_REALM', 'mep');
export const CLIENT_ID = strEnv('KEYCLOAK_CLIENT_ID', 'mep-dev-cli');

// Tải của kịch bản.
export const VUS = intEnv('VUS', 500); // số người dùng ảo của updates.js (mỗi người hỏi /api/updates mỗi 15 giây)
export const DURATION = strEnv('DURATION', '5m');
export const RATE = intEnv('RATE', 5); // số chứng từ mỗi giây của voucher-flow.js (lập, gửi duyệt, duyệt)
export const PRE_ALLOCATED_VUS = intEnv('PRE_ALLOCATED_VUS', 20);
export const MAX_VUS = intEnv('MAX_VUS', 200);

// Các tenant tham gia: danh sách chữ cái cách nhau bằng dấu phẩy, A và/hoặc B (mặc định cả hai).
export const TENANTS = strEnv('TENANTS', 'A,B')
  .split(',')
  .map((t) => t.trim().toUpperCase())
  .filter((t) => t !== '');

// Chu kỳ hỏi của giao diện (ADR 0007).
export const POLL_INTERVAL_SECONDS = 15;

// Ngưỡng của cổng (docs/phases/base, M6): p95 dưới 300 ms, lỗi dưới 0,1 %.
export const P95_MS = 300;
export const MAX_ERROR_RATE = 0.001;
