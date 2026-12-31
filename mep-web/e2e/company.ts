import { createHash, createHmac, randomBytes, randomUUID } from 'node:crypto';
import { type Browser, type Page } from '@playwright/test';
import { API_URL, OIDC_AUTHORITY, WEB_ORIGIN } from './stack-env.mjs';

/**
 * Dựng một doanh nghiệp nhỏ trên stack thử, đi đúng các đường của người thật: tài khoản tạo ở Keycloak, hồ sơ và vai trò do quản trị
 * doanh nghiệp (`admin.a`, đăng nhập hai lớp) giao qua API, vai trò mẫu do core-worker tạo. Không người nào ở đây có quyền cấu hình
 * sẵn của profile `dev`, nên test chứng minh được vai trò mẫu đủ quyền cho màn hình.
 */

const TENANT = '0193a000-0000-7000-8000-00000000000a';
const KEYCLOAK = new URL(OIDC_AUTHORITY).origin;
const TOKEN_ENDPOINT = `${OIDC_AUTHORITY}/protocol/openid-connect/token`;
/** Bí mật OTP của `admin.a` ở realm dev (infra/keycloak/realm-mep.json), chỉ dùng cho dev và test. */
const ADMIN_OTP_SECRET = 'mep-dev-otp-secret-admin-a';
/** Worker khởi tạo doanh nghiệp mỗi phút một lần. */
export const ROLES_WITHIN_MS = 150_000;

export interface Company {
  /** Đuôi riêng của lần chạy: bộ này chạy được nhiều lần trên cùng database. */
  run: string;
  /** Tên đăng nhập của từng người. */
  seller: string;
  colleague: string;
  manager: string;
  keeper: string;
  director: string;
  outsider: string;
  admin: string;
  buyer: string;
  foreman: string;
  accountant: string;
  chief: string;
  chair: string;
  table: string;
  warehouse: string;
}

/** Tên hiển thị, để kiểm chỗ nào hiện tên người. */
export const NAMES = {
  seller: 'Nguyễn Thị Bán Hàng',
  colleague: 'Lê Văn Đồng Nghiệp',
  manager: 'Trần Văn Trưởng Phòng',
  keeper: 'Hoàng Văn Thủ Kho',
  director: 'Vũ Thị Giám Đốc',
  outsider: 'Phạm Thị Chi Nhánh B',
  admin: 'Đỗ Thị Quản Trị',
  buyer: 'Bùi Văn Mua Hàng',
  foreman: 'Phan Văn Quản Đốc',
  accountant: 'Ngô Thị Kế Toán',
  chief: 'Đặng Văn Kế Toán Trưởng',
} as const;

function totp(secret: string): string {
  const counter = Buffer.alloc(8);
  counter.writeBigUInt64BE(BigInt(Math.floor(Date.now() / 30_000)));
  const hash = createHmac('sha1', secret).update(counter).digest();
  const offset = hash[hash.length - 1]! & 0x0f;
  return String((hash.readUInt32BE(offset) & 0x7fffffff) % 1_000_000).padStart(6, '0');
}

/** Gõ mã OTP ở trang Keycloak rồi chờ quay về `back`. */
export async function enterOtp(page: Page, secret: string, back: string): Promise<void> {
  const enter = async () => {
    await page.locator('#otp').fill(totp(secret));
    await page.locator('#kc-login').click();
  };
  await enter();
  const refused = page.locator('#otp[aria-invalid="true"]');
  await Promise.race([page.waitForURL(back), refused.waitFor({ timeout: 30_000 })]);
  if (await refused.isVisible()) {
    // Keycloak không nhận lại một mã đã dùng: người này vừa dùng mã của 30 giây này, nên chờ mã kế tiếp.
    await page.waitForTimeout(30_500 - (Date.now() % 30_000));
    await enter();
    await page.waitForURL(back);
  }
}

export async function json<T>(response: Response, what: string): Promise<T> {
  if (!response.ok) {
    throw new Error(`${what}: ${response.status} ${await response.text()}`);
  }
  return (await response.json()) as T;
}

/** Token của `admin.a` sau hai lớp. */
const adminToken = (browser: Browser) => userToken(browser, 'admin.a', ADMIN_OTP_SECRET);

/** Token của một người, qua đúng luồng trình duyệt của giao diện (code + PKCE). Có `otpSecret` thì đăng nhập hai lớp. */
export async function userToken(browser: Browser, username: string, otpSecret?: string): Promise<string> {
  const verifier = randomBytes(32).toString('base64url');
  // Tệp tĩnh, không phải trang của ứng dụng: chỉ cần đọc `code` trên địa chỉ.
  const redirect = `${WEB_ORIGIN}/config.json`;
  const context = await browser.newContext();
  const page = await context.newPage();
  try {
    const query = new URLSearchParams({
      client_id: 'mep-web',
      redirect_uri: redirect,
      response_type: 'code',
      scope: 'openid',
      code_challenge: createHash('sha256').update(verifier).digest('base64url'),
      code_challenge_method: 'S256',
      ...(otpSecret === undefined ? {} : { acr_values: 'mep-mfa' }),
    });
    await page.goto(`${OIDC_AUTHORITY}/protocol/openid-connect/auth?${query.toString()}`);
    await page.locator('#username').fill(username);
    await page.locator('#password').fill(username);
    await page.locator('#kc-login').click();
    if (otpSecret !== undefined) {
      await enterOtp(page, otpSecret, `${redirect}?**`);
    }
    await page.waitForURL(`${redirect}?**`);
    const code = new URL(page.url()).searchParams.get('code');
    if (code === null) {
      throw new Error(`Keycloak không trả code cho ${username}.`);
    }
    const body = new URLSearchParams({
      grant_type: 'authorization_code',
      client_id: 'mep-web',
      redirect_uri: redirect,
      code,
      code_verifier: verifier,
    });
    const tokens = await json<{ access_token: string }>(
      await fetch(TOKEN_ENDPOINT, { method: 'POST', body }),
      'Đổi code lấy token',
    );
    return tokens.access_token;
  } finally {
    await context.close();
  }
}

/** Token quản trị Keycloak, chỉ sống một phút nên lấy lại trước mỗi đợt dùng. */
export async function keycloakAdminToken(): Promise<string> {
  const { access_token } = await json<{ access_token: string }>(
    await fetch(`${KEYCLOAK}/realms/master/protocol/openid-connect/token`, {
      method: 'POST',
      body: new URLSearchParams({
        grant_type: 'password',
        client_id: 'admin-cli',
        username: 'admin',
        password: 'admin',
      }),
    }),
    'Token quản trị Keycloak',
  );
  return access_token;
}

/** Tạo tài khoản ở Keycloak như bên vận hành làm; trả `sub`. Có `otpSecret` thì tài khoản đã khai sẵn ứng dụng OTP. */
export async function createAccount(
  master: string,
  username: string,
  displayName: string,
  tenant = TENANT,
  otpSecret?: string,
): Promise<string> {
  const response = await fetch(`${KEYCLOAK}/admin/realms/mep/users`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${master}`, 'Content-Type': 'application/json' },
    body: JSON.stringify({
      username,
      enabled: true,
      emailVerified: true,
      email: `${username}@mep.test`,
      firstName: displayName,
      lastName: 'E2E',
      attributes: { tenant_id: [tenant] },
      credentials: [
        { type: 'password', value: username, temporary: false },
        ...(otpSecret === undefined
          ? []
          : [
              {
                type: 'otp',
                secretData: JSON.stringify({ value: otpSecret }),
                credentialData: JSON.stringify({
                  subType: 'totp',
                  digits: 6,
                  period: 30,
                  algorithm: 'HmacSHA1',
                  counter: 0,
                }),
              },
            ]),
      ],
    }),
  });
  const id = response.headers.get('Location')?.split('/').pop();
  if (response.status !== 201 || id === undefined) {
    throw new Error(`Tạo tài khoản ${username}: ${response.status} ${await response.text()}`);
  }
  return id;
}

/** Gọi lõi bằng token của một người. `etagOf` là đường đọc bản ghi, cho thao tác cần `If-Match`. */
export const coreAs =
  (token: string) =>
  async <T>(method: 'GET' | 'POST' | 'PUT', path: string, body?: object, etagOf?: string): Promise<T> => {
    const headers: Record<string, string> = { Authorization: `Bearer ${token}` };
    if (etagOf !== undefined) {
      headers['If-Match'] = (await fetch(`${API_URL}${etagOf}`, { headers })).headers.get('ETag') ?? '';
    }
    if (method === 'POST') {
      headers['Idempotency-Key'] = randomUUID();
    }
    if (body !== undefined) {
      headers['Content-Type'] = 'application/json';
    }
    const init = { method, headers, ...(body === undefined ? {} : { body: JSON.stringify(body) }) };
    return json<T>(await fetch(`${API_URL}${path}`, init), `${method} ${path}`);
  };

export async function createCompany(browser: Browser): Promise<Company> {
  const run = Date.now().toString(36);
  const token = await adminToken(browser);
  const core = coreAs(token);
  const add = (path: string, body: object) => core<{ id: string }>('POST', path, body).then(({ id }) => id);

  const unit = (code: string, name: string, unitType: string, parentId: string | null, taxCode: string | null = null) =>
    add('/api/org-units', { code: `${code}-${run}`, name, unitType, parentId, taxCode });
  // Người bán phải có mã số thuế thì hóa đơn mới gửi duyệt được; mã riêng cho từng lần chạy.
  const legalEntity = await unit('PN', 'Pháp nhân E2E', 'LEGAL_ENTITY', null, `01${String(Date.now()).slice(-8)}`);
  const branchA = await unit('CNA', 'Chi nhánh A', 'BRANCH', legalEntity);
  const branchB = await unit('CNB', 'Chi nhánh B', 'BRANCH', legalEntity);
  const piece = await add('/api/uoms', { code: `CAI-${run}`, name: 'Cái', decimals: 0 });
  const item = (code: string, name: string) =>
    add('/api/items', {
      code: `${code}-${run}`,
      name,
      itemType: 'FINISHED_GOOD',
      baseUomId: piece,
      accountingGroup: null,
      hasExpiry: null,
      shelfLifeDays: null,
      tracking: null,
      vatCategory: null,
    });
  await item('GHE', 'Ghế gỗ');
  await item('BAN', 'Bàn gỗ');
  await add('/api/warehouses', {
    code: `KHO-${run}`,
    name: 'Kho chi nhánh A',
    orgUnitId: branchA,
    warehouseType: 'STANDARD',
    address: null,
  });

  const deadline = Date.now() + ROLES_WITHIN_MS;
  let roles = new Map<string, string>();
  while (!roles.has('Nhân viên bán hàng')) {
    if (Date.now() > deadline) {
      throw new Error('core-worker chưa tạo vai trò mẫu: xem log core-worker.');
    }
    const { items } = await core<{ items: { id: string; name: string }[] }>('GET', '/api/roles?size=100');
    roles = new Map(items.map(({ id, name }) => [name, id]));
    if (!roles.has('Nhân viên bán hàng')) {
      await new Promise((resolve) => setTimeout(resolve, 3_000));
    }
  }

  const master = await keycloakAdminToken();
  const person = async (key: keyof typeof NAMES, role: string, orgUnitId: string | null): Promise<string> => {
    const username = `${key}-${run}`;
    const userId = await createAccount(master, username, NAMES[key]);
    await core('POST', '/api/users', { userId, displayName: NAMES[key] });
    await core('POST', `/api/users/${userId}/roles`, { roleId: roles.get(role), orgUnitId, exception: null });
    return username;
  };
  return {
    run,
    seller: await person('seller', 'Nhân viên bán hàng', branchA),
    colleague: await person('colleague', 'Nhân viên bán hàng', branchA),
    manager: await person('manager', 'Trưởng phòng kinh doanh', legalEntity),
    keeper: await person('keeper', 'Thủ kho', branchA),
    director: await person('director', 'Giám đốc', legalEntity),
    outsider: await person('outsider', 'Nhân viên bán hàng', branchB),
    admin: await person('admin', 'Quản trị doanh nghiệp', null),
    buyer: await person('buyer', 'Nhân viên mua hàng', null),
    foreman: await person('foreman', 'Quản đốc, kế hoạch', branchA),
    accountant: await person('accountant', 'Kế toán viên', null),
    chief: await person('chief', 'Kế toán trưởng', null),
    chair: `GHE-${run}`,
    table: `BAN-${run}`,
    warehouse: `KHO-${run}`,
  };
}
