import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { API_BASE_URL } from '@api/api-base-url';
import { Route, Router, UrlSegment, UrlTree, provideRouter } from '@angular/router';
import { authGuard } from '../auth/auth.guard';
import { AuthService } from '../auth/auth.service';
import { requireModule, requirePermission, requirePermissionEverywhere } from './permission.guards';
import { SessionStore } from './session.store';

type Status = 'idle' | 'loading' | 'ready' | 'error';

/** Kho giả: `ensureLoaded()` chuyển trạng thái idle → ready sau khi được gọi, như kho thật. */
function fakeStore(initial: Status, codes: string[]) {
  const status = signal<Status>(initial);
  const permissions = signal<ReadonlySet<string>>(new Set<string>());
  let release: () => void = () => undefined;
  const ensureLoaded = vi.fn((): Promise<void> => {
    if (status() === 'ready') {
      return Promise.resolve();
    }
    return new Promise<void>((resolve) => {
      release = () => {
        permissions.set(new Set(codes));
        status.set('ready');
        resolve();
      };
    });
  });
  return {
    status,
    permissions,
    ensureLoaded,
    release: () => release(),
    can: (code: string) => permissions().has(code),
    canEverywhere: (code: string) => permissions().has(`${code}@toàn-doanh-nghiệp`),
    canAnyInModule: (module: string) => [...permissions()].some((c) => c.startsWith(`${module}.`)),
  };
}

describe('permission guards', () => {
  let store: ReturnType<typeof fakeStore>;
  const authenticated = signal(true);
  const login = vi.fn();

  function setup(initial: Status, codes: string[]): void {
    authenticated.set(true);
    login.mockReset();
    login.mockReturnValue(true);
    store = fakeStore(initial, codes);
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: SessionStore, useValue: store },
        { provide: AuthService, useValue: { isAuthenticated: authenticated, login } },
      ],
    });
  }

  const route = {} as Route;
  const segments: UrlSegment[] = [];

  function run(guard: ReturnType<typeof requirePermission>): Promise<boolean | UrlTree> {
    return TestBed.runInInjectionContext(() => guard(route, segments, {} as never) as Promise<boolean | UrlTree>);
  }

  function expectDenied(result: boolean | UrlTree): void {
    expect(result).toBeInstanceOf(UrlTree);
    expect(TestBed.inject(Router).serializeUrl(result as UrlTree)).toBe('/khong-co-quyen');
  }

  it('trang tính trên cả doanh nghiệp: quyền ở một đơn vị thì chưa đủ', async () => {
    setup('ready', ['accounting.journal:read']);
    expectDenied(await run(requirePermissionEverywhere('accounting.journal:read')));
    store.permissions.set(new Set(['accounting.journal:read@toàn-doanh-nghiệp']));
    expect(await run(requirePermissionEverywhere('accounting.journal:read'))).toBe(true);
  });

  it('trang mở được bằng quyền của phân hệ khác: có một mã nào cũng đủ, cả ở trang lẫn ở phân hệ chứa nó', async () => {
    const codes = ['platform.tenant-setting:read', 'sales.setting:read'];
    setup('ready', []);
    store.permissions.set(new Set(['sales.setting:read']));
    await expect(run(requirePermission(...codes))).resolves.toBe(true);
    await expect(run(requireModule('platform', codes))).resolves.toBe(true);
    expectDenied(await run(requireModule('platform')));
    store.permissions.set(new Set(['sales.order:read']));
    expectDenied(await run(requirePermission(...codes)));
    expectDenied(await run(requireModule('platform', codes)));
  });

  it('requirePermission: có quyền thì cho qua', async () => {
    setup('ready', []);
    store.permissions.set(new Set(['sales.order:read']));
    await expect(run(requirePermission('sales.order:read'))).resolves.toBe(true);
    expect(store.ensureLoaded).toHaveBeenCalledTimes(1);
  });

  it('requirePermission: thiếu quyền thì chuyển sang /khong-co-quyen', async () => {
    setup('ready', []);
    store.permissions.set(new Set(['sales.order:read']));
    expectDenied(await run(requirePermission('sales.order:approve')));
  });

  it('requireModule: có quyền nào trong module thì qua, không thì /khong-co-quyen', async () => {
    setup('ready', []);
    store.permissions.set(new Set(['sales.order:read']));
    await expect(run(requireModule('sales'))).resolves.toBe(true);
    expectDenied(await run(requireModule('sal')));
    expectDenied(await run(requireModule('accounting')));
  });

  it('chờ phiên tải xong rồi mới quyết định (không xét trên tập quyền rỗng khi status là idle)', async () => {
    setup('idle', ['sales.order:read']);
    const pending = run(requirePermission('sales.order:read'));
    let settled = false;
    void pending.then(() => (settled = true));
    await Promise.resolve();
    await Promise.resolve();
    expect(store.ensureLoaded).toHaveBeenCalledTimes(1);
    expect(settled).toBe(false);

    store.release();
    await expect(pending).resolves.toBe(true);
  });

  it('chờ khi status là loading', async () => {
    setup('loading', ['sales.order:read']);
    const pending = run(requireModule('sales'));
    await Promise.resolve();
    expect(store.ensureLoaded).toHaveBeenCalledTimes(1);
    store.release();
    await expect(pending).resolves.toBe(true);
  });

  it('phiên tải lỗi: từ chối (không có quyền nào)', async () => {
    setup('error', []);
    const pending = run(requirePermission('sales.order:read'));
    store.release();
    expectDenied(await pending);
  });

  it('chưa đăng nhập: không gọi /api/me, chuyển sang Keycloak và không cho route khớp', async () => {
    setup('idle', ['sales.order:read']);
    authenticated.set(false);
    await expect(run(requirePermission('sales.order:read'))).resolves.toBe(false);
    await expect(run(requireModule('sales'))).resolves.toBe(false);
    expect(store.ensureLoaded).not.toHaveBeenCalled();
    expect(login).toHaveBeenCalled();
  });

  it('chưa đăng nhập và login() từ chối (loginError): trả UrlTree tới /dang-nhap-loi', async () => {
    setup('idle', ['sales.order:read']);
    authenticated.set(false);
    login.mockReturnValue(false);
    const result = await run(requireModule('sales'));
    expect(result).toBeInstanceOf(UrlTree);
    expect(TestBed.inject(Router).serializeUrl(result as UrlTree)).toBe('/dang-nhap-loi');
  });
});

@Component({ selector: 'mep-test-stub', template: '' })
class StubComponent {}

describe('permission guards trên router thật (canMatch chạy trước canActivate của route cha)', () => {
  const BASE = 'http://localhost:8180';
  const authenticated = signal(false);
  const login = vi.fn();
  let router: Router;
  let http: HttpTestingController;

  beforeEach(() => {
    authenticated.set(false);
    login.mockReset();
    login.mockReturnValue(true);
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: API_BASE_URL, useValue: BASE },
        { provide: AuthService, useValue: { isAuthenticated: authenticated, login } },
        provideRouter([
          {
            // Như route gốc ở app.routes.ts: canActivate:[authGuard], con canMatch theo module, khong-co-quyen và **.
            path: '',
            canActivate: [authGuard],
            children: [
              {
                path: 'sales',
                canMatch: [requireModule('sales')],
                children: [{ path: 'orders', component: StubComponent }],
              },
              { path: 'khong-co-quyen', component: StubComponent },
              { path: '**', component: StubComponent },
            ],
          },
        ]),
      ],
    });
    router = TestBed.inject(Router);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('chưa đăng nhập vào /sales/orders: login với đúng URL đích, không có request /api/me', async () => {
    const navigation = router.navigateByUrl('/sales/orders?page=2');
    await vi.waitFor(() => expect(login).toHaveBeenCalled());
    http.expectNone(`${BASE}/api/me`);
    await navigation;
    expect(login.mock.calls.every(([url]) => url === '/sales/orders?page=2')).toBe(true);
    http.expectNone(`${BASE}/api/me`);
    expect(router.url).not.toBe('/khong-co-quyen');
  });

  function me(permission: string) {
    return {
      kind: 'USER',
      name: 'sales.a',
      displayName: null,
      userId: '0193a000-0000-7000-8000-0000000000a1',
      tenantId: '0193a000-0000-7000-8000-00000000000a',
      permissions: [permission],
      grants: [{ permission, orgUnitId: null }],
    };
  }

  it('đã đăng nhập có quyền: vào được, /api/me được gọi một lần, không login', async () => {
    authenticated.set(true);
    const navigation = router.navigateByUrl('/sales/orders');
    const request = await vi.waitFor(() => http.expectOne(`${BASE}/api/me`));
    request.flush(me('sales.order:read'));
    await expect(navigation).resolves.toBe(true);
    expect(router.url).toBe('/sales/orders');
    expect(login).not.toHaveBeenCalled();
  });

  it('đã đăng nhập nhưng thiếu quyền của module: về /khong-co-quyen', async () => {
    authenticated.set(true);
    const navigation = router.navigateByUrl('/sales/orders');
    const request = await vi.waitFor(() => http.expectOne(`${BASE}/api/me`));
    request.flush(me('hr.payroll:read'));
    await navigation;
    expect(router.url).toBe('/khong-co-quyen');
    expect(login).not.toHaveBeenCalled();
  });
});
