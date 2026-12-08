import { expect, test, type Page, type Request } from '@playwright/test';
import { API_URL, OIDC_AUTHORITY, WEB_ORIGIN } from './stack-env.mjs';

const API = API_URL as string;
const AUTHORITY = OIDC_AUTHORITY as string;
const APP = WEB_ORIGIN as string;
const KEYCLOAK_ORIGIN = new URL(AUTHORITY).origin;
const AUTH_ENDPOINT = `${AUTHORITY}/protocol/openid-connect/auth`;
const TOKEN_ENDPOINT = `${AUTHORITY}/protocol/openid-connect/token`;

/** Tenant của sales.a ở realm dev (infra/keycloak/realm-mep.json). */
const TENANT_ID = '0193a000-0000-7000-8000-00000000000a';

/** Cờ "ẩn tab" dùng cho bước 7-8: ghi đè hai thuộc tính mà UpdatesService đọc rồi phát `visibilitychange`. */
async function setTabVisible(page: Page, visible: boolean): Promise<void> {
  await page.evaluate((isVisible) => {
    Object.defineProperty(document, 'visibilityState', {
      configurable: true,
      get: () => (isVisible ? 'visible' : 'hidden'),
    });
    Object.defineProperty(document, 'hidden', { configurable: true, get: () => !isVisible });
    document.dispatchEvent(new Event('visibilitychange'));
  }, visible);
}

/** Điền form đăng nhập của Keycloak (theme mặc định). */
async function submitKeycloakLogin(page: Page, user: string): Promise<void> {
  await page.locator('#username').fill(user);
  await page.locator('#password').fill(user);
  await page.locator('#kc-login').click();
}

/**
 * Thu thập thứ cần kiểm sau cùng: request `/api/updates`, request tới Keycloak (kèm header đầy đủ), lỗi console của chính ứng dụng và
 * lỗi script chưa bắt. Chỉ log của tài liệu thuộc origin ứng dụng (4300) mới tính: Keycloak có CSP và console riêng.
 */
function observe(page: Page) {
  const updates: { url: string; since: string | null; authorization: string | undefined }[] = [];
  const updateResponses: number[] = [];
  const me: { status: number | null; authorization: string | undefined }[] = [];
  const keycloakRequests: { url: string; method: string; authorization: string | undefined; pending: Promise<void> }[] =
    [];
  const consoleErrors: string[] = [];
  const cspViolations: string[] = [];
  const consoleWarnings: string[] = [];
  const pageErrors: string[] = [];

  page.on('request', (request: Request) => {
    const url = new URL(request.url());
    if (request.url().startsWith(`${API}/api/updates`)) {
      const entry = {
        url: request.url(),
        since: url.searchParams.get('since'),
        authorization: undefined as string | undefined,
      };
      updates.push(entry);
      void request.allHeaders().then((headers) => (entry.authorization = headers['authorization']));
    }
    if (request.url() === `${API}/api/me`) {
      const entry = { status: null as number | null, authorization: undefined as string | undefined };
      me.push(entry);
      void request.allHeaders().then((headers) => (entry.authorization = headers['authorization']));
      void request.response().then((response) => (entry.status = response?.status() ?? null));
    }
    if (url.origin === KEYCLOAK_ORIGIN) {
      const entry = {
        url: request.url(),
        method: request.method(),
        authorization: undefined as string | undefined,
        pending: Promise.resolve(),
      };
      entry.pending = request.allHeaders().then((headers) => {
        entry.authorization = headers['authorization'];
      });
      keycloakRequests.push(entry);
    }
  });
  page.on('response', (response) => {
    if (response.url().startsWith(`${API}/api/updates`)) {
      updateResponses.push(response.status());
    }
  });
  page.on('console', (message) => {
    const text = message.text();
    const fromApp = message.location().url.startsWith(APP) || message.location().url === '';
    if (!fromApp) {
      return;
    }
    if (text.includes('Refused to') || text.includes('violates the following Content Security Policy')) {
      cspViolations.push(text);
    } else if (message.type() === 'error') {
      // Bản production không có /config.local.json (khóa PrimeUI cục bộ của máy dev): máy chủ tĩnh trả 404 và Chromium ghi dòng này.
      if (!(text.startsWith('Failed to load resource') && message.location().url.endsWith('/config.local.json'))) {
        consoleErrors.push(`${text} @ ${message.location().url}`);
      }
    } else if (message.type() === 'warning') {
      consoleWarnings.push(text);
    }
  });
  page.on('pageerror', (error) => pageErrors.push(error.message));

  return { updates, updateResponses, me, keycloakRequests, consoleErrors, cspViolations, consoleWarnings, pageErrors };
}

/**
 * `[PrimeUI]` cảnh báo thiếu khóa giấy phép: e2e chạy không có `primeLicenseKey` (khóa là bí mật cục bộ của người dùng, không vào
 * repo hay CI) nên PrimeNG ghi `console.warn('[PrimeUI] …')` và chèn biểu ngữ đỏ trong shadow DOM đóng. Đó là điều mong đợi: bộ
 * kiểm tra không dựa vào biểu ngữ, và chỉ bỏ đúng cảnh báo này khỏi danh sách cảnh báo lạ.
 */
function unexpectedWarnings(warnings: string[]): string[] {
  return warnings.filter((text) => !text.includes('[PrimeUI]'));
}

function assertNoClientProblems(seen: ReturnType<typeof observe>): void {
  expect(seen.cspViolations, 'CSP chặn tài nguyên của ứng dụng').toEqual([]);
  expect(seen.pageErrors, 'lỗi script chưa bắt').toEqual([]);
  expect(seen.consoleErrors, 'lỗi console của ứng dụng').toEqual([]);
}

async function expectKeycloakLoginPage(page: Page): Promise<void> {
  await expect(page.locator('#username')).toBeVisible();
  await expect(page.locator('#kc-login')).toBeVisible();
  await expect(page.locator('body')).not.toContainText(/Invalid redirect uri|Invalid parameter|redirect_uri/i);
}

test.describe('Giao diện trên stack thật (bản build production, CSP chặt)', () => {
  test('đăng nhập, shell, polling và đăng xuất', async ({ page, context }) => {
    // Đồng hồ giả (thời gian vẫn tự chạy): cho phép "tiến 16 giây" mà không chờ thật.
    await page.clock.install();
    const seen = observe(page);

    await test.step('1. Mở "/" chuyển sang trang đăng nhập Keycloak (code + PKCE S256)', async () => {
      await page.goto('/');
      await page.waitForURL((url) => url.href.startsWith(AUTH_ENDPOINT));
      const url = new URL(page.url());
      expect(url.searchParams.get('code_challenge_method')).toBe('S256');
      expect(url.searchParams.get('response_type')).toBe('code');
      expect(url.searchParams.get('client_id')).toBe('mep-web');
      expect(url.searchParams.get('redirect_uri')).toBe(`${APP}/`);
      expect(url.searchParams.get('code_challenge')).toMatch(/^[A-Za-z0-9_-]{43}$/);
      expect(url.searchParams.get('state')).toBeTruthy();
      expect(url.searchParams.get('scope')).not.toContain('offline_access');
      expect(url.searchParams.get('client_secret')).toBeNull();
      expect(url.searchParams.get('access_token')).toBeNull();
      await expectKeycloakLoginPage(page);
    });

    await test.step('2. Đăng nhập sales.a', async () => {
      await submitKeycloakLogin(page, 'sales.a');
    });

    await test.step('3. Về giao diện: tên người dùng và tenant', async () => {
      await page.waitForURL(`${APP}/`);
      await expect(page.getByTestId('user-name')).toHaveText('Nhân viên bán hàng A');
      const tenant = page.getByTestId('tenant');
      await expect(tenant).toHaveText('Doanh nghiệp mẫu A');
      await expect(tenant).toHaveAttribute('title', TENANT_ID);
      // URL sau callback không còn tham số của giao thức (thư viện thay URL bằng replaceState).
      expect(page.url()).not.toMatch(/[?&](code|state|session_state|iss)=/);
    });

    await test.step('4. /api/me 200 mang Bearer, không request nào tới Keycloak mang Authorization', async () => {
      await expect.poll(() => seen.me.length).toBeGreaterThanOrEqual(1);
      await expect.poll(() => seen.me[0]?.status).toBe(200);
      expect(seen.me[0]?.authorization).toMatch(/^Bearer [\w-]+\.[\w-]+\.[\w-]+$/);
      // Đối chứng âm: không token thì lõi từ chối.
      const anonymous = await page.request.get(`${API}/api/me`);
      expect(anonymous.status()).toBe(401);
    });

    await test.step('5. Menu có "Bán hàng", không có "Kế toán"', async () => {
      const side = page.locator('aside');
      await expect(side).toContainText('Bán hàng');
      await expect(side).not.toContainText('Kế toán');
    });

    await test.step('6. /api/updates đầu tiên không có since; tiến 16 giây thì request thứ hai có since', async () => {
      await expect.poll(() => seen.updates.length).toBeGreaterThanOrEqual(1);
      expect(seen.updates[0]?.since).toBeNull();
      expect(seen.updates).toHaveLength(1);
      await expect.poll(() => seen.updateResponses.length).toBe(1);
      await page.clock.fastForward(16_000);
      await expect.poll(() => seen.updates.length).toBe(2);
      expect(seen.updates[1]?.since).toBeTruthy();
      await expect.poll(() => seen.updateResponses.length).toBe(2);
    });

    await test.step('7. Tab ẩn thì tiến 60 giây không sinh request', async () => {
      const before = seen.updates.length;
      await setTabVisible(page, false);
      await page.clock.fastForward(60_000);
      await page.waitForTimeout(1_000);
      expect(seen.updates).toHaveLength(before);
    });

    await test.step('8. Tab hiện lại thì thêm đúng một request trong 2 giây', async () => {
      const before = seen.updates.length;
      await setTabVisible(page, true);
      await expect.poll(() => seen.updates.length, { timeout: 2_000 }).toBe(before + 1);
      await page.waitForTimeout(1_000);
      expect(seen.updates).toHaveLength(before + 1);
    });

    await test.step('9. Đăng xuất về trang đăng nhập Keycloak, không lỗi "Invalid redirect uri"', async () => {
      await page.getByRole('button', { name: 'Đăng xuất' }).click();
      await page.waitForURL(
        (url) =>
          url.href.startsWith(AUTH_ENDPOINT) || url.href.startsWith(`${AUTHORITY}/protocol/openid-connect/logout`),
      );
      await expectKeycloakLoginPage(page);
      // Tải lại trang đăng nhập vẫn là trang đăng nhập (không có phiên cũ tự vào).
      await page.reload();
      await expectKeycloakLoginPage(page);
    });

    await test.step('9b. Tab mới trong cùng phiên trình duyệt không tự đăng nhập bằng người dùng cũ', async () => {
      const second = await context.newPage();
      await second.goto('/');
      await second.waitForURL((url) => url.href.startsWith(AUTH_ENDPOINT));
      await expectKeycloakLoginPage(second);
      await expect(second.getByTestId('user-name')).toHaveCount(0);
      await second.close();
    });

    await test.step('Không có request tới Keycloak mang Authorization; không vi phạm CSP', async () => {
      await Promise.all(seen.keycloakRequests.map((entry) => entry.pending));
      expect(seen.keycloakRequests.length).toBeGreaterThan(0);
      const withAuthorization = seen.keycloakRequests.filter((entry) => entry.authorization !== undefined);
      expect(withAuthorization.map((entry) => `${entry.method} ${entry.url}`)).toEqual([]);
      assertNoClientProblems(seen);
      expect(unexpectedWarnings(seen.consoleWarnings)).toEqual([]);
    });
  });

  test('liên kết sâu /sales khi chưa đăng nhập đi thẳng tới Keycloak rồi về đúng trang', async ({ page }) => {
    // Không bao giờ được nháy "Không tìm thấy trang" trong lúc chuyển sang Keycloak.
    await page.exposeFunction('__notFoundSeen', () => {
      notFoundSeen = true;
    });
    let notFoundSeen = false;
    await page.addInitScript(() => {
      const check = (): void => {
        if (document.body?.innerText.includes('Không tìm thấy trang')) {
          (window as unknown as { __notFoundSeen: () => void }).__notFoundSeen();
        }
      };
      new MutationObserver(check).observe(document, { childList: true, subtree: true, characterData: true });
    });
    const seen = observe(page);

    await page.goto('/sales');
    await page.waitForURL((url) => url.href.startsWith(AUTH_ENDPOINT));
    await expectKeycloakLoginPage(page);
    expect(notFoundSeen).toBe(false);

    await submitKeycloakLogin(page, 'sales.a');
    await page.waitForURL(`${APP}/sales`);
    await expect(page.getByTestId('user-name')).toHaveText('Nhân viên bán hàng A');
    await expect(page.getByRole('heading', { name: 'Phân hệ Bán hàng' })).toBeVisible();
    expect(notFoundSeen).toBe(false);
    assertNoClientProblems(seen);
  });

  test('bản production không có /dev/showcase', async ({ page }) => {
    const seen = observe(page);
    await page.goto('/dev/showcase');
    await expect(page.getByRole('heading', { name: 'Không tìm thấy trang' })).toBeVisible();
    expect(new URL(page.url()).origin).toBe(APP);
    await expect(page.locator('body')).not.toContainText(/showcase/i);
    assertNoClientProblems(seen);
  });

  test('401 từ lõi: làm mới token một lần rồi gửi lại, không đăng nhập lại', async ({ page }) => {
    // Lần đầu /api/updates bị trả 401 (token coi như hết hạn): giao diện phải gọi token endpoint với grant_type=refresh_token
    // đúng một lần rồi gửi lại request với access token mới. Không dùng đồng hồ giả: token thật còn hạn 300 giây.
    const tokenBodies: string[] = [];
    const seen = observe(page);
    let blocked = 0;
    await page.route(`${API}/api/updates*`, async (route) => {
      if (blocked === 0) {
        blocked += 1;
        await route.fulfill({
          status: 401,
          contentType: 'application/problem+json',
          headers: { 'Access-Control-Allow-Origin': APP, Vary: 'Origin' },
          body: JSON.stringify({ status: 401, code: 'MEP-API-UNAUTHORIZED', detail: 'Phiên không hợp lệ.' }),
        });
        return;
      }
      await route.continue();
    });
    page.on('request', (request) => {
      if (request.url() === TOKEN_ENDPOINT && request.method() === 'POST') {
        tokenBodies.push(request.postData() ?? '');
      }
    });

    await page.goto('/');
    await page.waitForURL((url) => url.href.startsWith(AUTH_ENDPOINT));
    const tokenRequestsBeforeLogin = tokenBodies.length;
    await submitKeycloakLogin(page, 'sales.a');
    await page.waitForURL(`${APP}/`);
    await expect(page.getByTestId('user-name')).toHaveText('Nhân viên bán hàng A');

    await expect.poll(() => seen.updates.length, { timeout: 20_000 }).toBeGreaterThanOrEqual(2);
    await expect.poll(() => seen.updateResponses.filter((status) => status === 200).length).toBeGreaterThanOrEqual(1);
    await page.waitForTimeout(500);

    const refreshes = tokenBodies
      .slice(tokenRequestsBeforeLogin)
      .filter((body) => body.includes('grant_type=refresh_token'));
    expect(refreshes, 'số lần gọi refresh_token').toHaveLength(1);
    expect(blocked).toBe(1);
    const [first, second] = seen.updates;
    expect(first?.authorization).toMatch(/^Bearer /);
    expect(second?.authorization).toMatch(/^Bearer /);
    expect(second?.authorization, 'request gửi lại phải mang access token mới').not.toBe(first?.authorization);
    // Vẫn ở trong ứng dụng, không bị đẩy sang Keycloak.
    expect(new URL(page.url()).origin).toBe(APP);
    await expect(page.getByTestId('user-name')).toBeVisible();
    expect(seen.cspViolations).toEqual([]);
    expect(seen.pageErrors).toEqual([]);
  });
});
