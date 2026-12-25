// Vòng bán đầu–cuối trên stack thật (GĐ 2 lát 4, ADR 0049): bốn tiến trình core-api, core-worker, integration-gateway, Keycloak với token
// thật và PostgreSQL thật. Tạo dữ liệu qua API, bán, giao, lập hóa đơn, chờ hóa đơn điện tử (giả lập) phát hành và bút toán ghi sổ.
// Chỉ dành cho stack dev trống (infra/docker/smoke.sh gọi). Cần Node 20+.
//   API_URL=http://127.0.0.1:8180 KEYCLOAK_URL=http://127.0.0.1:8280 node infra/docker/sales-einvoice-e2e.mjs
import { randomUUID } from 'node:crypto';
import { writeFileSync } from 'node:fs';

const API = process.env.API_URL ?? 'http://127.0.0.1:8180';
const GATEWAY = process.env.GATEWAY_URL ?? 'http://127.0.0.1:8190';
const TOKEN_URL = `${process.env.KEYCLOAK_URL ?? 'http://127.0.0.1:8280'}/realms/mep/protocol/openid-connect/token`;
const TAG = Date.now().toString(36).toUpperCase();
const today = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Ho_Chi_Minh' }).format(new Date());

const tokens = new Map();

async function token(user) {
  const cached = tokens.get(user);
  if (cached && cached.until > Date.now()) return cached.value;
  const response = await fetch(TOKEN_URL, {
    method: 'POST',
    body: new URLSearchParams({ grant_type: 'password', client_id: 'mep-dev-cli', username: user, password: user }),
  });
  if (!response.ok) throw new Error(`không lấy được token của ${user}: ${response.status}`);
  const value = (await response.json()).access_token;
  tokens.set(user, { value, until: Date.now() + 120_000 });
  return value;
}

const subject = async (user) =>
  JSON.parse(Buffer.from((await token(user)).split('.')[1], 'base64url').toString()).sub;

/** Gọi API dưới tên `user`; trả thân JSON kèm `etag`, hoặc văn bản khi không phải JSON. */
async function call(user, method, path, { body, etag } = {}) {
  const headers = { Authorization: `Bearer ${await token(user)}` };
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  if (method === 'POST') headers['Idempotency-Key'] = randomUUID();
  if (etag) headers['If-Match'] = etag;
  const response = await fetch(API + path, { method, headers, body: body && JSON.stringify(body) });
  const text = await response.text();
  if (!response.ok) throw new Error(`${user} ${method} ${path}: ${response.status} ${text}`);
  const json = (response.headers.get('content-type') ?? '').includes('json');
  return { status: response.status, etag: response.headers.get('etag'), data: json ? JSON.parse(text) : text };
}

const post = (user, path, body, etag) => call(user, 'POST', path, { body, etag });
const get = (user, path) => call(user, 'GET', path);

async function waitFor(what, seconds, probe) {
  const deadline = Date.now() + seconds * 1000;
  let last;
  while (Date.now() < deadline) {
    last = await probe();
    if (last.done) return last.value;
    await new Promise((resolve) => setTimeout(resolve, 3000));
  }
  throw new Error(`${what}: quá ${seconds} giây, lần cuối ${JSON.stringify(last?.value)}`);
}

function check(what, actual, expected) {
  if (actual !== expected) throw new Error(`${what}: được '${actual}', cần '${expected}'`);
  console.log(`OK  ${what} = ${expected}`);
}

const ADMIN = 'admin.a';
const MAKER = 'sales.a';
const APPROVER = 'salesmgr.a';

// Vai trò mẫu do job tenant-provisioning của core-worker tạo (mỗi phút): có nó là có cả luồng duyệt và quy tắc hạch toán mặc định.
const manager = await waitFor('vai trò mẫu của tenant A', 150, async () => {
  const roles = (await get(ADMIN, '/api/roles?size=200')).data;
  const found = (roles.items ?? roles).find((role) => role.name === 'Trưởng phòng kinh doanh');
  return { done: Boolean(found), value: found };
});

// Quyền qua vai trò thật, như quản trị doanh nghiệp giao.
async function grant(user, name, permissions, extraRoles = []) {
  const role = (await post(ADMIN, '/api/roles', { name: `${name} ${TAG}`, description: null, permissions })).data;
  const id = await subject(user);
  await post(ADMIN, '/api/users', { userId: id, displayName: user }).catch((error) => {
    if (!/: 409 /.test(error.message)) throw error;
  });
  for (const roleId of [role.id, ...extraRoles]) {
    await post(ADMIN, `/api/users/${id}/roles`, { roleId, orgUnitId: null, exception: null });
  }
}
await grant(MAKER, 'E2E lập', [
  'masterdata.org-unit:create',
  'masterdata.uom:create',
  'masterdata.item:create',
  'masterdata.warehouse:create',
  'masterdata.customer:read',
  'masterdata.customer:create',
  'masterdata.customer-credit-limit:update',
  'accounting.period:create',
  'finance.cash-account:create',
  'finance.bank-statement:read',
  'finance.bank-statement:create',
  'inventory.stock-move:read',
  'inventory.stock-move:create',
  'sales.order:read',
  'sales.order:create',
  'sales.invoice:read',
  'sales.invoice:create',
  'hr.time-clock:read',
  'hr.time-clock:create',
  'hr.time-clock:update',
  'hr.time-punch:read',
]);
await grant(
  APPROVER,
  'E2E duyệt',
  [
    'masterdata.customer:read',
    'masterdata.customer:approve',
    'masterdata.customer-credit-limit:approve',
    'inventory.stock-move:read',
    'inventory.stock-move:approve',
    'sales.order:read',
    'sales.order:approve',
    'sales.invoice:read',
    'sales.invoice:approve',
    'platform.integration-job:read',
    'accounting.open-item:read',
  ],
  [manager.id],
);
// Người dùng đã gọi lõi trước đó (smoke.sh gọi /api/me) thì quyền cũ còn trong cache tối đa 60 giây.
for (const [user, permission] of [
  [MAKER, 'sales.invoice:create'],
  [APPROVER, 'sales.invoice:approve'],
]) {
  await waitFor(`quyền mới của ${user}`, 90, async () => {
    const { permissions } = (await get(user, '/api/me')).data;
    return { done: permissions.includes(permission), value: permissions.length };
  });
}
console.log('OK  đã giao vai trò cho người lập và người duyệt');

await post(MAKER, '/api/fiscal-years', { year: Number(today.slice(0, 4)) }).catch((error) => {
  if (!/: 4(09|22) /.test(error.message)) throw error;
});
const org = (
  await post(MAKER, '/api/org-units', {
    code: `DN-${TAG}`,
    name: `Công ty E2E ${TAG}`,
    unitType: 'LEGAL_ENTITY',
    parentId: null,
    taxCode: '0101234567',
  })
).data;
// Lấy sao kê từ ngân hàng giả lập (GĐ 5 lát 2c): yêu cầu sớm để nó chạy song song với vòng bán, kiểm ở cuối.
const daysAgo = (days) =>
  new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Ho_Chi_Minh' }).format(new Date(Date.now() - days * 86_400_000));
const bank = (
  await post(MAKER, '/api/cash-accounts', {
    code: `NH-${TAG}`,
    name: 'Ngân hàng E2E',
    kind: 'BANK',
    ledgerAccountCode: '112',
    orgUnitId: org.id,
    bankName: 'BIDV',
    bankAccountNo: '1234567890',
  })
).data;
const bankRequest = await post(MAKER, '/api/bank-statement-requests', {
  cashAccountId: bank.id,
  periodFrom: daysAgo(3),
  periodTo: daysAgo(1),
});
check('yêu cầu lấy sao kê', bankRequest.status, 202);

// Máy chấm công giả gửi lượt quẹt thẳng tới gateway (GĐ 5 lát 3c, ADR 0062).
const device = await post(MAKER, '/api/time-clocks', { code: `MCC-${TAG}`, name: 'Cổng E2E' });
const { key } = (await call(MAKER, 'PUT', `/api/time-clocks/${device.data.id}/key`, { etag: device.etag })).data;
async function punch(deviceKey, extra = {}) {
  const punches = [{ cardNo: `E2E-${TAG}`, punchedAt: new Date(Date.now() - 3_600_000).toISOString(), ...extra }];
  const response = await fetch(`${GATEWAY}/api/timeclock/punches`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'X-Device-Key': deviceKey },
    body: JSON.stringify({ punches }),
  });
  return { status: response.status, text: await response.text() };
}
const at = new Date(Date.now() - 7_200_000).toISOString();
const receipt = (accepted, duplicates) => `{"accepted":${accepted},"duplicates":${duplicates},"rejected":0}`;
check('máy gửi lượt quẹt', (await punch(key, { punchedAt: at })).text, receipt(1, 0));
check('máy gửi lại', (await punch(key, { punchedAt: at })).text, receipt(0, 1));
check('khóa sai', (await punch('x'.repeat(43))).status, 401);
const biometric = await punch(key, { fingerprint: 'Rk1SMAEC' });
check('trường sinh trắc bị từ chối', biometric.status, 400);
check('phản hồi không nhắc lại nội dung', biometric.text.includes('Rk1SMAEC'), false);
const stored = (await get(MAKER, `/api/time-punches?unmatched=true&from=${daysAgo(1)}&to=${today}`)).data.items;
check('lượt quẹt ở lõi', stored.filter((row) => row.cardNo === `E2E-${TAG}` && row.source === 'DEVICE').length, 1);
// smoke.sh dùng khóa này để thử lúc lõi tắt.
if (process.env.DEVICE_KEY_FILE) writeFileSync(process.env.DEVICE_KEY_FILE, key);

const uom = (await post(MAKER, '/api/uoms', { code: `C${TAG}`, name: 'Cái', decimals: 0 })).data;
const item = (
  await post(MAKER, '/api/items', {
    code: `HH-${TAG}`,
    name: 'Ghế G01',
    itemType: 'MERCHANDISE',
    accountingGroup: null,
    baseUomId: uom.id,
    tracking: 'NONE',
    hasExpiry: false,
    shelfLifeDays: null,
    vatCategory: null,
  })
).data;
const warehouse = (
  await post(MAKER, '/api/warehouses', {
    code: `K-${TAG}`,
    name: 'Kho chính',
    warehouseType: 'STANDARD',
    orgUnitId: org.id,
    address: null,
  })
).data;
const customer = await post(MAKER, '/api/customers', {
  code: `KH-${TAG}`,
  name: 'Khách hàng E2E',
  taxCode: null,
  address: 'Hà Nội',
  paymentTermDays: 30,
});
const customerId = customer.data.id;
const active = await post(APPROVER, `/api/customers/${customerId}/approve`, undefined, customer.etag);
const proposal = await call(MAKER, 'PUT', `/api/customers/${customerId}/credit-limit`, {
  body: { creditLimit: '100000000', reason: 'Khách hàng của kịch bản đầu cuối' },
  etag: active.etag,
});
check('đề nghị tăng hạn mức', proposal.status, 202);
const change = (await get(APPROVER, `/api/customer-credit-limit-changes?customerId=${customerId}`)).data.items[0];
const changeTag = (await get(APPROVER, `/api/customer-credit-limit-changes/${change.id}`)).etag;
await post(APPROVER, `/api/customer-credit-limit-changes/${change.id}/approve`, { note: null }, changeTag);
console.log('OK  danh mục và hạn mức công nợ');

/** Người lập trình, người duyệt duyệt; trả chứng từ sau khi duyệt. */
async function submitAndApprove(path, id) {
  await post(MAKER, `${path}/${id}/submit`, {});
  const { etag } = await get(APPROVER, `${path}/${id}`);
  return (await post(APPROVER, `${path}/${id}/approve`, {}, etag)).data;
}

const opening = (
  await post(MAKER, '/api/stock-moves', {
    moveType: 'OPENING',
    docDate: today,
    warehouseId: warehouse.id,
    lines: [{ itemId: item.id, uomId: uom.id, quantity: '10', unitCost: '60000' }],
  })
).data;
check('tồn đầu kỳ', (await submitAndApprove('/api/stock-moves', opening.id)).status, 'POSTED');

const order = (
  await post(MAKER, '/api/sales-orders', {
    orgUnitId: org.id,
    docDate: today,
    customerId,
    warehouseId: warehouse.id,
    description: 'Bán ghế',
    lines: [{ itemId: item.id, uomId: uom.id, quantity: '4', unitPrice: '100000' }],
  })
).data;
check('đơn bán', (await submitAndApprove('/api/sales-orders', order.id)).status, 'APPROVED');

const delivery = (
  await post(MAKER, '/api/stock-moves/from-source', {
    sourceDocType: 'SALES_ORDER',
    sourceDocId: order.id,
    docDate: today,
  })
).data;
check('phiếu xuất', (await submitAndApprove('/api/stock-moves', delivery.id)).status, 'POSTED');

const deliveryLine = (await get(MAKER, `/api/delivery-lines?customerId=${customerId}`)).data.items[0];
const invoice = (
  await post(MAKER, '/api/sales-invoices', {
    orgUnitId: org.id,
    docDate: today,
    customerId,
    description: 'Bán ghế',
    lines: [{ deliveryLineId: deliveryLine.id, quantity: '4' }],
  })
).data;
check('hóa đơn chờ phát hành', (await submitAndApprove('/api/sales-invoices', invoice.id)).einvoiceStatus, 'PENDING_ISSUE');

// core-worker gửi (tối đa 1 phút), gateway phát hành và ghi kết quả về (vài giây), core-worker áp (tối đa 1 phút) rồi hạch toán.
const posted = await waitFor('hóa đơn phát hành và ghi sổ', 240, async () => {
  const value = (await get(MAKER, `/api/sales-invoices/${invoice.id}`)).data;
  return { done: value.status === 'POSTED' || value.einvoiceStatus === 'FAILED', value };
});
check('trạng thái hóa đơn', posted.status, 'POSTED');
check('hóa đơn điện tử', posted.einvoiceStatus, 'ISSUED');
const xml = (await get(MAKER, `/api/sales-invoices/${invoice.id}/einvoice-xml`)).data;
check('XML mang đúng số hóa đơn', xml.includes(`<SHDon>${posted.einvoiceNo}</SHDon>`), true);
check('XML mang tổng thanh toán', xml.includes('<TgTTTBSo>440000</TgTTTBSo>'), true);
const jobs = (await get(APPROVER, '/api/integration-jobs')).data.items.filter((job) => job.sourceDocId === invoice.id);
check('việc tích hợp', jobs.map((job) => job.status).join(), 'SUCCEEDED');
const fetched = await waitFor('sao kê từ ngân hàng giả lập', 180, async () => {
  const value = (await get(MAKER, `/api/bank-statement-requests/${bankRequest.data.id}`)).data;
  return { done: value.status !== 'PENDING', value };
});
check('lấy sao kê', fetched.status, 'DONE');
const statement = (await get(MAKER, `/api/bank-statements/${fetched.statementId}`)).data;
check('giao dịch của ba ngày', statement.lineCount, 6);
console.log(`OK  vòng bán đầu–cuối: hóa đơn ${posted.docNo}, hóa đơn điện tử ${posted.einvoiceSeries}-${posted.einvoiceNo}`);
