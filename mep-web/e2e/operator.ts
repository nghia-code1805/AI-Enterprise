import { randomUUID } from 'node:crypto';
import { type Browser } from '@playwright/test';
import { createAccount, json, keycloakAdminToken, userToken } from './company';
import { API_URL, OIDC_AUTHORITY } from './stack-env.mjs';

/** Đóng vai đội vận hành MEP: đăng ký doanh nghiệp mới và xử lý hàng đợi yêu cầu tài khoản, qua đúng API của họ. */

const KEYCLOAK = new URL(OIDC_AUTHORITY).origin;

interface AccountRequest {
  id: string;
  tenantId: string;
  requestType: string;
  username: string | null;
  displayName: string | null;
}

/** Gọi lõi bằng một token; trả thân và `ETag`. */
export async function call<T>(
  token: string,
  method: 'GET' | 'POST' | 'PUT',
  path: string,
  body?: object,
  ifMatch?: string,
): Promise<{ data: T; etag: string }> {
  const response = await fetch(`${API_URL}${path}`, {
    method,
    headers: {
      Authorization: `Bearer ${token}`,
      ...(body === undefined ? {} : { 'Content-Type': 'application/json' }),
      ...(method === 'POST' ? { 'Idempotency-Key': randomUUID() } : {}),
      ...(ifMatch === undefined ? {} : { 'If-Match': ifMatch }),
    },
    ...(body === undefined ? {} : { body: JSON.stringify(body) }),
  });
  const etag = response.headers.get('ETag') ?? '';
  return { data: response.status === 204 ? (undefined as T) : await json<T>(response, `${method} ${path}`), etag };
}

async function operatorToken(): Promise<string> {
  const { access_token } = await json<{ access_token: string }>(
    await fetch(`${OIDC_AUTHORITY}/protocol/openid-connect/token`, {
      method: 'POST',
      body: new URLSearchParams({
        grant_type: 'client_credentials',
        client_id: 'mep-integration',
        // Bí mật dev của realm-mep.json, chỉ dùng ở stack thử.
        client_secret: 'mep-integration-dev-secret',
      }),
    }),
    'Token của bên vận hành',
  );
  return access_token;
}

/** Đăng ký một doanh nghiệp có đúng một người quản trị; core-worker tạo vai trò mẫu và giao vai trò cho người đó. */
export async function registerTenant(
  code: string,
  name: string,
  admin: string,
  adminName: string,
  otpSecret?: string,
): Promise<string> {
  const master = await keycloakAdminToken();
  // Tài khoản phải có trước vì lúc đăng ký cần `sub`; mã doanh nghiệp chỉ biết sau khi đăng ký nên gắn lại.
  const sub = await createAccount(master, admin, adminName, randomUUID(), otpSecret);
  const { data } = await call<{ id: string }>(await operatorToken(), 'POST', '/api/operator/tenants', {
    code,
    name,
    planCode: null,
    adminUserId: sub,
    adminDisplayName: adminName,
  });
  const account = `${KEYCLOAK}/admin/realms/mep/users/${sub}`;
  const headers = { Authorization: `Bearer ${master}`, 'Content-Type': 'application/json' };
  const user = await json<{ attributes: object }>(await fetch(account, { headers }), 'Đọc tài khoản quản trị');
  const updated = await fetch(account, {
    method: 'PUT',
    headers,
    body: JSON.stringify({ ...user, attributes: { ...user.attributes, tenant_id: [data.id] } }),
  });
  if (!updated.ok) {
    throw new Error(`Gắn doanh nghiệp cho tài khoản quản trị: ${updated.status} ${await updated.text()}`);
  }
  return data.id;
}

/**
 * Xử lý mọi yêu cầu đang chờ của doanh nghiệp; trả tên đăng nhập của những người vừa có tài khoản. Yêu cầu khóa chỉ báo xong mà không
 * khóa ở Keycloak, để thấy được phần của lõi: người còn phiên đăng nhập vẫn mất hết quyền.
 */
export async function processAccountRequests(tenant: string): Promise<string[]> {
  const token = await operatorToken();
  const master = await keycloakAdminToken();
  const { data } = await call<AccountRequest[]>(token, 'GET', '/api/operator/account-requests');
  const created: string[] = [];
  for (const { id, requestType, username, displayName } of data.filter(({ tenantId }) => tenantId === tenant)) {
    await call(token, 'POST', `/api/operator/account-requests/${id}/claim`);
    let keycloakSub: string | null = null;
    if (requestType === 'CREATE_USER') {
      keycloakSub = await createAccount(master, username!, displayName!, tenant);
      created.push(username!);
    }
    await call(token, 'POST', `/api/operator/account-requests/${id}/complete`, { keycloakSub });
  }
  return created;
}

/** Một khách hàng đã duyệt, có hạn mức công nợ đã duyệt: người lập, người duyệt và Giám đốc là ba người khác nhau. */
export async function approvedCustomer(
  browser: Browser,
  people: { seller: string; manager: string; director: string },
  customer: { code: string; name: string; creditLimit: string },
): Promise<void> {
  const [seller, manager, director] = [
    await userToken(browser, people.seller),
    await userToken(browser, people.manager),
    await userToken(browser, people.director),
  ];
  const created = await call<{ id: string }>(seller, 'POST', '/api/customers', {
    code: customer.code,
    name: customer.name,
    taxCode: null,
    address: null,
    paymentTermDays: 30,
  });
  const path = `/api/customers/${created.data.id}`;
  const approved = await call(manager, 'POST', `${path}/approve`, undefined, created.etag);
  const reason = 'Khách mua theo hợp đồng năm';
  await call(manager, 'PUT', `${path}/credit-limit`, { creditLimit: customer.creditLimit, reason }, approved.etag);
  const changes = await call<{ items: { id: string }[] }>(
    director,
    'GET',
    `/api/customer-credit-limit-changes?customerId=${created.data.id}`,
  );
  const change = `/api/customer-credit-limit-changes/${changes.data.items[0]!.id}`;
  const { etag } = await call(director, 'GET', change);
  await call(director, 'POST', `${change}/approve`, undefined, etag);
}
