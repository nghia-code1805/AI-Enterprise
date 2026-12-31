import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { API_BASE_URL } from '@api/api-base-url';
import type { MeResponse } from '@api/generated';
import { SessionStore } from './session.store';

const BASE = 'http://localhost:8180';
const TENANT = '0193a000-0000-7000-8000-00000000000a';

/** `GET /api/me` của `sales.a` (khớp `application-dev.yml`): ba quyền, toàn tenant. */
const SALES_A: MeResponse = {
  kind: 'USER',
  name: 'sales.a',
  displayName: 'Nhân viên bán hàng A',
  userId: '0193a000-0000-7000-8000-0000000000a1',
  tenantId: TENANT,
  tenantName: 'Công ty Hoa Sen',
  permissions: ['sales.order:create', 'sales.order:read', 'sales.quote:create'],
  grants: [
    { permission: 'sales.order:create', orgUnitId: null },
    { permission: 'sales.order:read', orgUnitId: null },
    { permission: 'sales.quote:create', orgUnitId: null },
  ],
  mfa: { permissions: [], validUntil: null, acrValues: 'mep-mfa' },
};

describe('SessionStore', () => {
  let store: InstanceType<typeof SessionStore>;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), { provide: API_BASE_URL, useValue: BASE }],
    });
    store = TestBed.inject(SessionStore);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  async function loadWith(me: MeResponse): Promise<void> {
    const done = store.load();
    http.expectOne(`${BASE}/api/me`).flush(me);
    await done;
  }

  it('trước khi tải: status idle, không có quyền nào, can() sai, không tên và không tenant', () => {
    expect(store.status()).toBe('idle');
    expect(store.me()).toBeNull();
    expect(store.permissions().size).toBe(0);
    expect(store.can('sales.order:read')).toBe(false);
    expect(store.canAnyInModule('sales')).toBe(false);
    expect(store.displayName()).toBeNull();
    expect(store.tenantId()).toBeNull();
    expect(store.tenantName()).toBeNull();
  });

  it('load() gọi GET /api/me và đặt status loading rồi ready', async () => {
    const done = store.load();
    expect(store.status()).toBe('loading');
    const req = http.expectOne(`${BASE}/api/me`);
    expect(req.request.method).toBe('GET');
    req.flush(SALES_A);
    await done;
    expect(store.status()).toBe('ready');
    expect(store.me()).toEqual(SALES_A);
  });

  it('sales.a: can() đúng với quyền được cấp, sai với quyền khác', async () => {
    await loadWith(SALES_A);
    expect(store.can('sales.order:read')).toBe(true);
    expect(store.can('sales.quote:create')).toBe(true);
    expect(store.can('sales.order:approve')).toBe(false);
    expect(store.can('accounting.journal:read')).toBe(false);
    expect(store.can('')).toBe(false);
    expect(store.permissions().has('sales.order:create')).toBe(true);
  });

  it('canAnyInModule khớp tiền tố "<module>." (sales đúng, sal sai, sales. sai)', async () => {
    await loadWith(SALES_A);
    expect(store.canAnyInModule('sales')).toBe(true);
    expect(store.canAnyInModule('sal')).toBe(false);
    expect(store.canAnyInModule('sales.order')).toBe(false);
    expect(store.canAnyInModule('accounting')).toBe(false);
    expect(store.canAnyInModule('')).toBe(false);
  });

  it('quyền chỉ có ở grants (cấp theo đơn vị) cũng được tính; quyền ở permissions cũng được tính', async () => {
    await loadWith({
      ...SALES_A,
      permissions: ['sales.order:read'],
      grants: [{ permission: 'hr.payroll:read', orgUnitId: '0193a000-0000-7000-8000-0000000000b1' }],
    });
    expect(store.can('hr.payroll:read')).toBe(true);
    expect(store.can('sales.order:read')).toBe(true);
    expect(store.canAnyInModule('hr')).toBe(true);
  });

  it('canEverywhere chỉ đúng khi quyền giao ở toàn doanh nghiệp', async () => {
    const journal = 'accounting.journal:read';
    await loadWith({
      ...SALES_A,
      grants: [{ permission: journal, orgUnitId: '0193a000-0000-7000-8000-0000000000b1' }],
    });
    expect(store.can(journal)).toBe(true);
    expect(store.canEverywhere(journal)).toBe(false);
    await loadWith({ ...SALES_A, grants: [{ permission: journal, orgUnitId: null }] });
    expect(store.canEverywhere(journal)).toBe(true);
  });

  it('displayName và tenantId lấy từ /api/me; displayName rỗng thì dùng name', async () => {
    await loadWith(SALES_A);
    expect(store.displayName()).toBe('Nhân viên bán hàng A');
    expect(store.tenantId()).toBe(TENANT);
    expect(store.tenantName()).toBe('Công ty Hoa Sen');

    await loadWith({ ...SALES_A, displayName: null });
    expect(store.displayName()).toBe('sales.a');
  });

  it('lỗi tải: status error, không có quyền', async () => {
    const done = store.load();
    http.expectOne(`${BASE}/api/me`).flush({ code: 'MEP-API-UNAUTHENTICATED' }, { status: 401, statusText: 'x' });
    await done;
    expect(store.status()).toBe('error');
    expect(store.me()).toBeNull();
    expect(store.can('sales.order:read')).toBe(false);
  });

  it('lỗi mạng: status error', async () => {
    const done = store.load();
    http.expectOne(`${BASE}/api/me`).error(new ProgressEvent('error'));
    await done;
    expect(store.status()).toBe('error');
  });

  it('tải lại sau lỗi được và hết lỗi', async () => {
    const first = store.load();
    http.expectOne(`${BASE}/api/me`).flush('', { status: 500, statusText: 'x' });
    await first;
    expect(store.status()).toBe('error');
    await loadWith(SALES_A);
    expect(store.status()).toBe('ready');
    expect(store.can('sales.order:read')).toBe(true);
  });

  it('tải lại thất bại sau khi đã ready: bỏ quyền cũ (đóng theo mặc định)', async () => {
    await loadWith(SALES_A);
    const again = store.load();
    http.expectOne(`${BASE}/api/me`).flush('', { status: 503, statusText: 'x' });
    await again;
    expect(store.status()).toBe('error');
    expect(store.can('sales.order:read')).toBe(false);
  });

  it('hai load() đồng thời chỉ gửi một request và cùng chờ kết quả', async () => {
    const a = store.load();
    const b = store.load();
    http.expectOne(`${BASE}/api/me`).flush(SALES_A);
    await Promise.all([a, b]);
    expect(store.status()).toBe('ready');
    expect(store.can('sales.order:read')).toBe(true);
  });

  it('chủ thể dịch vụ (kind SERVICE) không phải người dùng của giao diện: status error, không quyền', async () => {
    await loadWith({
      kind: 'SERVICE',
      name: 'mep-integration',
      displayName: null,
      userId: null,
      tenantId: null,
      tenantName: null,
      permissions: ['platform.actuator:read'],
      grants: [],
      mfa: null,
    });
    expect(store.status()).toBe('error');
    expect(store.me()).toBeNull();
    expect(store.can('platform.actuator:read')).toBe(false);
  });

  it('người dùng không có tenantId: status error (token không hợp lệ cho lõi, không dựng phiên)', async () => {
    await loadWith({ ...SALES_A, tenantId: null });
    expect(store.status()).toBe('error');
    expect(store.can('sales.order:read')).toBe(false);
  });

  it('ensureLoaded(): idle thì tải, ready thì không gọi lại, đang tải thì chờ cùng request', async () => {
    const first = store.ensureLoaded();
    const second = store.ensureLoaded();
    http.expectOne(`${BASE}/api/me`).flush(SALES_A);
    await Promise.all([first, second]);
    expect(store.status()).toBe('ready');

    await store.ensureLoaded();
    http.expectNone(`${BASE}/api/me`);
  });

  it('ensureLoaded() sau lỗi thì thử tải lại', async () => {
    const first = store.ensureLoaded();
    http.expectOne(`${BASE}/api/me`).flush('', { status: 500, statusText: 'x' });
    await first;
    expect(store.status()).toBe('error');

    const second = store.ensureLoaded();
    http.expectOne(`${BASE}/api/me`).flush(SALES_A);
    await second;
    expect(store.status()).toBe('ready');
  });

  it('clear() xóa phiên và bỏ kết quả của lần tải đang bay (đăng xuất giữa chừng)', async () => {
    await loadWith(SALES_A);
    expect(store.can('sales.order:read')).toBe(true);
    store.clear();
    expect(store.status()).toBe('idle');
    expect(store.can('sales.order:read')).toBe(false);

    const inFlight = store.load();
    store.clear();
    http.expectOne(`${BASE}/api/me`).flush(SALES_A);
    await inFlight;
    expect(store.status()).toBe('idle');
    expect(store.me()).toBeNull();
    expect(store.can('sales.order:read')).toBe(false);
  });
});
