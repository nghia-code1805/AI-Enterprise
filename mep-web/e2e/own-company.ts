import { expect, type Browser, type Page } from '@playwright/test';
import { coreAs, createAccount, enterOtp, json, keycloakAdminToken, ROLES_WITHIN_MS, userToken } from './company';
import { call, registerTenant } from './operator';
import { API_URL } from './stack-env.mjs';

/**
 * Một doanh nghiệp riêng cho bài kiểm cần sổ sách trống: số dư đầu kỳ nạp một lần cho cả doanh nghiệp, và kỳ kế toán khóa thì không ai
 * ghi sổ được nữa. Mọi người đều có mã OTP, vì ở môi trường thật các việc về tiền đòi đăng nhập hai lớp.
 */

export type Core = ReturnType<typeof coreAs>;

export interface OwnCompany<P extends string> {
  run: string;
  /** Pháp nhân duy nhất của doanh nghiệp. */
  legalEntity: string;
  /** Tên đăng nhập theo vai của bài kiểm. */
  login: Record<P, string>;
  /** Gọi lõi bằng quyền của từng người, đã đăng nhập hai lớp. */
  core: Record<P | 'admin', Core>;
  token: Record<P, string>;
  /** Lõi có đòi đăng nhập hai lớp không: stack thử chạy profile `dev` nên mặc định là không (`MEP_E2E_MFA=true` thì có). */
  twoFactor: boolean;
}

const otpOf = (username: string): string => `otp-e2e-${username}`;

/** Đăng ký doanh nghiệp, chờ core-worker tạo vai trò mẫu, rồi lập người dùng. `people` là vai → [vai trò mẫu, tên hiển thị]. */
export async function createOwnCompany<P extends string>(
  browser: Browser,
  people: Record<P, readonly [role: string, name: string]>,
): Promise<OwnCompany<P>> {
  const run = Date.now().toString(36);
  const adminLogin = `quantri-${run}`;
  const tenant = await registerTenant(`dn-${run}`, 'Nội thất E2E', adminLogin, 'Đỗ Thị Quản Trị', otpOf(adminLogin));
  const admin = coreAs(await userToken(browser, adminLogin, otpOf(adminLogin)));

  let roles = new Map<string, string>();
  await expect(async () => {
    const { items } = await admin<{ items: { id: string; name: string }[] }>('GET', '/api/roles?size=100');
    roles = new Map(items.map(({ id, name }) => [name, id]));
    expect(roles.has('Kế toán trưởng')).toBe(true);
  }).toPass({ timeout: ROLES_WITHIN_MS });

  const { id: legalEntity } = await admin<{ id: string }>('POST', '/api/org-units', {
    code: `PN-${run}`,
    name: 'Công ty Nội thất E2E',
    unitType: 'LEGAL_ENTITY',
    parentId: null,
    taxCode: `01${String(Date.now()).slice(-8)}`,
  });

  const master = await keycloakAdminToken();
  const login = {} as Record<P, string>;
  const token = {} as Record<P, string>;
  const core = { admin } as Record<P | 'admin', Core>;
  for (const [key, [role, name]] of Object.entries(people) as [P, readonly [string, string]][]) {
    const username = `${key}-${run}`;
    const userId = await createAccount(master, username, name, tenant, otpOf(username));
    await admin('POST', '/api/users', { userId, displayName: name });
    await admin('POST', `/api/users/${userId}/roles`, { roleId: roles.get(role), orgUnitId: null, exception: null });
    login[key] = username;
    token[key] = await userToken(browser, username, otpOf(username));
    core[key] = coreAs(token[key]);
  }
  const { mfa } = await admin<{ mfa: { permissions: string[] } | null }>('GET', '/api/me');
  return { run, legalEntity, login, core, token, twoFactor: (mfa?.permissions.length ?? 0) > 0 };
}

/** Nhập một tệp CSV rồi ghi chính thức, như ở trang "Nhập từ tệp". */
export async function importCsv(token: string, kind: string, lines: readonly string[]): Promise<void> {
  const uploaded = await fetch(`${API_URL}/api/import-batches?kind=${kind}&fileName=${kind}.csv`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'text/csv' },
    body: lines.join('\n'),
  });
  const batch = await json<{ id: string; errorRows: number }>(uploaded, `Nạp tệp ${kind}`);
  expect(batch.errorRows, `Dòng lỗi của tệp ${kind}`).toBe(0);
  await call(token, 'POST', `/api/import-batches/${batch.id}/commit`, undefined, uploaded.headers.get('ETag') ?? '');
}

/**
 * Bấm nút cần hai lớp lần đầu: đồng ý xác thực, gõ OTP ở Keycloak, quay về đúng trang. Người dùng còn phải bấm lại nút đó. Lõi không đòi
 * hai lớp thì không làm gì.
 */
export async function stepUp(
  company: { twoFactor: boolean },
  page: Page,
  username: string,
  button: string,
): Promise<void> {
  if (!company.twoFactor) {
    return;
  }
  const back = page.url();
  await page.getByRole('button', { name: button, exact: true }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Xác thực', exact: true }).click();
  await expect(page.locator('#password, #otp').first()).toBeVisible();
  if (await page.locator('#password').isVisible()) {
    await page.locator('#password').fill(username);
    await page.locator('#kc-login').click();
  }
  await enterOtp(page, otpOf(username), back);
  await expect(page.getByTestId('user-name')).toBeVisible();
}
