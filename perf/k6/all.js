// Cổng của M6: cả hai kịch bản chạy CÙNG LÚC trên một ứng dụng đo tải: VUS người dùng hỏi /api/updates mỗi 15 giây (mặc định 500) và
// RATE chứng từ mỗi giây đi hết lập -> gửi duyệt -> duyệt (mặc định 5). Ngưỡng: lỗi dưới 0,1 % và p95 dưới 300 ms cho từng loại request.
// Chạy: perf/k6/run.sh all. Cần ứng dụng đo tải (perf/k6/README.md).
import { acquireTokens } from './lib/auth.js';
import { TENANTS } from './lib/config.js';
import { updatesScenario, updatesThresholds, pollersFor } from './updates.js';
import { voucherScenario, voucherThresholds, voucherUsers } from './voucher-flow.js';

// k6 chỉ gọi hàm được xuất ở script chính; hai kịch bản khai `exec` trỏ vào hai hàm này.
export { updatesPoll } from './updates.js';
export { voucherFlow } from './voucher-flow.js';

export const options = {
  scenarios: { updates: updatesScenario, vouchers: voucherScenario },
  // Hai bộ ngưỡng dùng chung khóa http_req_failed và checks (cùng nội dung): gộp lại thành một.
  thresholds: Object.assign({}, updatesThresholds, voucherThresholds),
};

export function setup() {
  return {
    runId: Date.now().toString(36),
    tokens: acquireTokens([...pollersFor(TENANTS), ...voucherUsers(TENANTS)]),
  };
}
