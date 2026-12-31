import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { API_BASE_URL } from '@api/api-base-url';
import type { MeResponse } from '@api/generated';
import { SessionStore } from '../session/session.store';
import type { MepModuleInfo } from './app-module';
import { buildMenu, workMenu } from './menu';

const BASE = 'http://localhost:8180';
const TENANT = '0193a000-0000-7000-8000-00000000000a';

const MODULES: readonly MepModuleInfo[] = [
  { code: 'accounting', label: 'Kế toán', icon: 'pi pi-calculator', phase: 1 },
  { code: 'sales', label: 'Bán hàng', icon: 'pi pi-shopping-cart', phase: 2 },
  { code: 'hr', label: 'Nhân sự', icon: 'pi pi-users', phase: 4 },
];

const allowing = (...modules: string[]) => ({
  canAnyInModule: (module: string) => modules.includes(module),
  can: () => false,
  canEverywhere: () => false,
});

function meOf(permissions: string[]): MeResponse {
  return {
    kind: 'USER',
    name: 'u',
    displayName: 'U',
    userId: '0193a000-0000-7000-8000-0000000000a1',
    tenantId: TENANT,
    tenantName: null,
    permissions,
    grants: permissions.map((permission) => ({ permission, orgUnitId: null })),
    mfa: { permissions: [], validUntil: null, acrValues: 'mep-mfa' },
  };
}

describe('workMenu', () => {
  it('ai cũng có Trang chủ; chỉ người có quyền duyệt mới có Chờ duyệt', () => {
    expect(workMenu(undefined).map((item) => item.label)).toEqual(['Trang chủ']);
    expect(workMenu(null).map((item) => item.label)).toEqual(['Trang chủ', 'Chờ duyệt']);
  });

  it('người nhập được từ tệp có thêm mục đó, kể cả khi không duyệt gì', () => {
    expect(workMenu(undefined, true).map((item) => item.label)).toEqual(['Trang chủ', 'Nhập từ tệp']);
    expect(workMenu('3', true).map((item) => item.routerLink)).toEqual(['/', '/approvals', '/imports']);
  });

  it('có việc chờ thì mục Chờ duyệt mang số, không có thì không', () => {
    expect(workMenu(null)[1]?.badge).toBeUndefined();
    expect(workMenu('12+')[1]?.badge).toEqual({ text: '12+', label: 'việc đang chờ' });
  });
});

const MODULES_WITH_PAGE = {
  code: 'accounting',
  path: 'accounting',
  label: 'Kế toán',
  icon: 'pi pi-book',
  phase: 1,
} as const;

describe('buildMenu', () => {
  it('phân hệ mà người dùng chỉ mở được một trang bằng quyền của phân hệ khác vẫn hiện, với đúng trang đó', () => {
    const platform: MepModuleInfo = {
      code: 'platform',
      label: 'Quản trị',
      icon: 'pi pi-cog',
      phase: 0,
      pages: [
        { path: 'users', label: 'Người dùng', permission: 'platform.user:read' },
        { path: 'settings', label: 'Cài đặt', permission: ['platform.tenant-setting:read', 'sales.setting:read'] },
      ],
    };
    const session = { ...allowing(), can: (code: string) => code === 'sales.setting:read' };
    expect(buildMenu([platform], session)[0]?.children?.map((item) => item.label)).toEqual(['Cài đặt']);
    expect(buildMenu([platform], allowing())).toEqual([]);
    // Có quyền trong phân hệ mà không mở được trang nào (ví dụ chỉ được nhập tệp).
    expect(buildMenu([platform], allowing('platform'))).toHaveLength(1);
    expect(buildMenu([{ ...platform, complete: true }], allowing('platform'))).toEqual([]);
  });

  it('không có quyền nào: menu rỗng', () => {
    expect(buildMenu(MODULES, allowing())).toEqual([]);
  });

  it('chỉ giữ phân hệ mà người dùng có quyền, theo thứ tự của danh mục', () => {
    const menu = buildMenu(MODULES, allowing('sales', 'accounting'));
    expect(menu.map((item) => item.label)).toEqual(['Kế toán', 'Bán hàng']);
  });

  it('mỗi mục trỏ tới /<code> và mang biểu tượng của phân hệ', () => {
    const [item] = buildMenu(MODULES, allowing('sales'));
    expect(item).toEqual({ label: 'Bán hàng', routerLink: '/sales', icon: 'pi pi-shopping-cart' });
  });

  it('phân hệ có trang mở được thành nhóm; trang thiếu quyền không hiện', () => {
    const modules: MepModuleInfo[] = [
      {
        code: 'sales',
        label: 'Bán hàng',
        icon: 'pi pi-shopping-cart',
        phase: 2,
        pages: [
          { path: 'orders', label: 'Đơn bán', permission: 'sales.order:read' },
          { path: 'invoices', label: 'Hóa đơn', permission: 'sales.invoice:read' },
        ],
      },
    ];
    const session = { ...allowing('sales'), can: (code: string) => code === 'sales.order:read' };
    expect(buildMenu(modules, session)[0]?.children).toEqual([{ label: 'Đơn bán', routerLink: '/sales/orders' }]);
    // Có quyền trong phân hệ nhưng chưa trang nào của quyền đó được làm: vẫn vào được trang giữ chỗ.
    expect(buildMenu(modules, allowing('sales'))[0]).not.toHaveProperty('children');
  });

  it('danh mục rỗng cho menu rỗng; không đổi danh mục đầu vào', () => {
    expect(buildMenu([], allowing('sales'))).toEqual([]);
    const copy = structuredClone(MODULES);
    buildMenu(MODULES, allowing('sales'));
    expect(MODULES).toEqual(copy);
  });
});

describe('buildMenu với SessionStore thật', () => {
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

  async function loadWith(permissions: string[]): Promise<void> {
    const done = store.load();
    http.expectOne(`${BASE}/api/me`).flush(meOf(permissions));
    await done;
  }

  it('quyền của sales.a (sales.*) cho đúng một mục "Bán hàng"', async () => {
    await loadWith(['sales.order:create', 'sales.order:read', 'sales.quote:create']);
    expect(buildMenu(MODULES, store).map((item) => item.label)).toEqual(['Bán hàng']);
  });

  it('quyền của accountant.a (accounting.*) cho đúng một mục "Kế toán"', async () => {
    await loadWith(['accounting.journal:create', 'accounting.journal:read']);
    expect(buildMenu(MODULES, store).map((item) => item.label)).toEqual(['Kế toán']);
  });

  it('chưa tải phiên (không quyền): menu rỗng', () => {
    expect(buildMenu(MODULES, store)).toEqual([]);
  });

  it('trang tính trên cả doanh nghiệp chỉ hiện với người có quyền ở toàn doanh nghiệp', () => {
    const modules: MepModuleInfo[] = [
      {
        ...MODULES_WITH_PAGE,
        pages: [{ path: 'entries', label: 'Sổ cái', permission: 'accounting.journal:read', wholeTenant: true }],
      },
    ];
    const session = { ...allowing('accounting'), can: () => true };
    expect(buildMenu(modules, session)[0]).not.toHaveProperty('children');
    expect(buildMenu(modules, { ...session, canEverywhere: () => true })[0]?.children).toHaveLength(1);
  });
});
