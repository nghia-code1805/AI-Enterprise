import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Route, Router } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { provideMepUi } from '@ui';
import { AuthService } from './core/auth/auth.service';
import { AppBootstrap } from './core/bootstrap/app-bootstrap';
import { APP_MODULES } from './core/layout/app-module';
import { SessionStore } from './core/session/session.store';
import { UpdatesService } from './core/updates/updates.service';
import { MODULE_CATALOG } from './app.modules';
import { ApiClient } from './api/api-client';
import { routes } from './app.routes';
import { InboxCount } from './core/approvals/inbox-count';
import { NEVER } from 'rxjs';

const shell = (): Route => {
  const found = routes.find((route) => route.path === '' && route.children !== undefined);
  if (found === undefined) {
    throw new Error('Không thấy route Shell');
  }
  return found;
};

describe('routes', () => {
  describe('cấu trúc', () => {
    it('mỗi phân hệ của app.modules.ts có đúng một route lazy (loadChildren + canMatch) và ngược lại', () => {
      const lazy = (shell().children ?? []).filter(
        (route) => route.loadChildren !== undefined && route.path !== 'imports',
      );
      expect(lazy.map((route) => route.path).sort()).toEqual(MODULE_CATALOG.map((m) => m.code).sort());
      for (const route of lazy) {
        expect(route.canMatch).toHaveLength(1);
      }
    });

    it('data của route phân hệ: menu là mã, breadcrumb là nhãn', () => {
      for (const item of MODULE_CATALOG) {
        const route = (shell().children ?? []).find((r) => r.path === item.code);
        expect(route?.data).toEqual({ menu: item.code, breadcrumb: item.label });
      }
    });

    it('Shell có authGuard và nằm sau trang lỗi đăng nhập; ** là route cuối cùng, ngoài shell', () => {
      expect(shell().canActivate).toHaveLength(1);
      const paths = routes.map((route) => route.path);
      expect(paths.indexOf('dang-nhap-loi')).toBeGreaterThanOrEqual(0);
      expect(paths.indexOf('dang-nhap-loi')).toBeLessThan(paths.indexOf('**'));
      expect(paths[paths.length - 1]).toBe('**');
    });

    it('khong-co-quyen nằm trong shell', () => {
      expect((shell().children ?? []).some((route) => route.path === 'khong-co-quyen')).toBe(true);
    });

    it('không route nào dùng tên query của callback đăng nhập làm tham số đường dẫn', () => {
      const reserved = ['code', 'state', 'session_state', 'iss', 'error', 'error_description'];
      const all = JSON.stringify(routes.map((r) => [r.path, (r.children ?? []).map((c) => c.path)]));
      for (const name of reserved) {
        expect(all).not.toContain(`:${name}`);
      }
    });
  });

  describe('điều hướng thật với dịch vụ giả', () => {
    const authenticated = signal(true);
    const loginError = signal(false);
    const allowed = signal<readonly string[]>([]);
    const redirecting = signal(false);
    const login = vi.fn<(url?: string) => boolean>(() => true);
    let harness: RouterTestingHarness;

    beforeEach(async () => {
      authenticated.set(true);
      loginError.set(false);
      allowed.set([]);
      login.mockClear();
      redirecting.set(false);
      login.mockImplementation(() => {
        redirecting.set(true); // như AuthService thật: cờ bật khi đã chuyển sang Keycloak
        return true;
      });
      // PrimeNG 22 cảnh báo thiếu khóa giấy phép ở console (showcase dựng thành phần PrimeNG); test không kiểm điều đó.
      vi.spyOn(console, 'warn').mockImplementation(() => undefined);
      TestBed.configureTestingModule({
        providers: [
          provideRouter(routes),
          provideMepUi(),
          { provide: APP_MODULES, useValue: MODULE_CATALOG },
          {
            provide: SessionStore,
            useValue: {
              status: signal('ready'),
              displayName: signal('Người dùng thử'),
              tenantId: signal('0193a000-0000-7000-8000-00000000000a'),
              tenantName: signal<string | null>(null),
              ensureLoaded: () => Promise.resolve(),
              canAnyInModule: (module: string) => allowed().includes(module),
              can: () => false,
              canEverywhere: () => false,
            },
          },
          {
            provide: AuthService,
            useValue: {
              isAuthenticated: authenticated,
              loginError,
              login,
              redirectingToLogin: redirecting,
              loggingOut: signal(false),
              logoutFailed: signal(false),
              logout: vi.fn(),
              retryLogin: vi.fn(),
            },
          },
          { provide: UpdatesService, useValue: { connectionLost: signal(false), watchAny: () => () => undefined } },
          { provide: InboxCount, useValue: { isApprover: () => false, text: () => null } },
          { provide: ApiClient, useValue: { get: () => NEVER } },
          { provide: AppBootstrap, useValue: { reloadSession: vi.fn() } },
        ],
      });
      harness = await RouterTestingHarness.create();
    });

    afterEach(() => vi.restoreAllMocks());

    const page = () => harness.routeNativeElement as HTMLElement;
    const url = () => TestBed.inject(Router).url;

    it.each(MODULE_CATALOG.map((m) => [m.code, m.label, 'pages' in m ? null : m.phase] as const))(
      'phân hệ %s: có quyền thì mở trang đầu của phân hệ (lazy); chưa có màn hình thì nói giai đoạn làm',
      async (code, label, phase) => {
        allowed.set([code]);
        await harness.navigateByUrl(`/${code}`);
        expect(url()).toBe(`/${code}`);
        expect(page().textContent).toContain(`Phân hệ ${label}`);
        expect(page().textContent).toContain(phase === null ? '' : `GĐ ${String(phase)}`);
      },
    );

    it.each(MODULE_CATALOG.map((m) => m.code))('phân hệ %s: thiếu quyền thì về /khong-co-quyen', async (code) => {
      await harness.navigateByUrl(`/${code}`);
      expect(url()).toBe('/khong-co-quyen');
      expect(page().textContent).toContain('Không có quyền');
    });

    it('chỉ có quyền của một phân hệ thì phân hệ khác bị chặn', async () => {
      allowed.set(['sales']);
      await harness.navigateByUrl('/accounting');
      expect(url()).toBe('/khong-co-quyen');
    });

    it('trang chủ hiện trong shell khi đã đăng nhập', async () => {
      await harness.navigateByUrl('/');
      expect(page().querySelector('[data-testid="user-name"]')?.textContent).toContain('Người dùng thử');
      expect(page().querySelector('h1')?.textContent).toBe('Việc của bạn');
    });

    it('liên kết sâu khi chưa đăng nhập: chuyển sang đăng nhập với đúng URL đích, không phải trang không có quyền', async () => {
      authenticated.set(false);
      await harness.navigateByUrl('/sales').catch(() => undefined);
      expect(login).toHaveBeenCalledWith('/sales');
      expect(url()).not.toBe('/khong-co-quyen');
      expect(page().textContent).not.toContain('Không có quyền');
      // Trong lúc chờ Keycloak, route bị chặn không được rơi vào `**` rồi nháy trang 404.
      expect(page().textContent).not.toContain('Không tìm thấy trang');
      expect(page().textContent).toContain('Đang chuyển tới trang đăng nhập');
    });

    it('chưa đăng nhập, login bị chặn (nghi vòng lặp): rơi vào trang lỗi đăng nhập chứ không để trắng', async () => {
      authenticated.set(false);
      login.mockImplementation(() => false);
      await harness.navigateByUrl('/sales');
      expect(url()).toBe('/dang-nhap-loi');
      expect(page().querySelector('[data-testid="login-error"]')).not.toBeNull();
    });

    it('/dang-nhap-loi hiện ngay cả khi chưa đăng nhập (ngoài shell, trước **)', async () => {
      authenticated.set(false);
      await harness.navigateByUrl('/dang-nhap-loi');
      expect(page().querySelector('[data-testid="login-error"]')).not.toBeNull();
    });

    it('đường dẫn lạ: trang 404 (ngoài shell, không cần đăng nhập)', async () => {
      authenticated.set(false);
      await harness.navigateByUrl('/khong-co-trang-nay');
      expect(page().textContent).toContain('Không tìm thấy');
      expect(login).not.toHaveBeenCalled();
    });

    it('/dev/showcase có trong bản test (dev) và hiện ngoài shell, không cần đăng nhập', async () => {
      authenticated.set(false);
      await harness.navigateByUrl('/dev/showcase');
      expect(page().querySelector('[data-mep-showcase]')).not.toBeNull();
      expect(login).not.toHaveBeenCalled();
    });
  });
});
