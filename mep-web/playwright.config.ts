import { defineConfig, devices } from '@playwright/test';
import { WEB_ORIGIN } from './e2e/stack-env.mjs';

/**
 * e2e trên stack thật (`npm run e2e:stack` dựng PostgreSQL + Keycloak + core-api rồi chạy bộ này). Bản build production
 * của giao diện do `e2e/serve-dist.mjs` phục vụ ở 4300, kèm CSP chặt.
 */
export default defineConfig({
  testDir: 'e2e',
  testMatch: '**/*.spec.ts',
  fullyParallel: false,
  workers: 1,
  retries: 0,
  timeout: 120_000,
  expect: { timeout: 15_000 },
  forbidOnly: !!process.env['CI'],
  reporter: [['list'], ['html', { open: 'never' }]],
  use: {
    baseURL: WEB_ORIGIN,
    // Không thấy phần tử thì hỏng ngay, không chờ hết giờ của cả test.
    actionTimeout: 15_000,
    // Vết (trace) ghi cả thân phản hồi, kể cả `/config.json` mà `serve-dist.mjs` dựng từ MEP_E2E_PRIME_LICENSE_KEY: có khóa
    // PrimeUI thì tắt vết để khóa không lọt vào báo cáo hay artifact.
    trace: process.env['MEP_E2E_PRIME_LICENSE_KEY'] ? 'off' : 'retain-on-failure',
  },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'] } }],
  webServer: {
    command: 'node e2e/serve-dist.mjs',
    url: `${WEB_ORIGIN}/config.json`,
    reuseExistingServer: false,
    timeout: 30_000,
    stdout: 'pipe',
    stderr: 'pipe',
  },
});
