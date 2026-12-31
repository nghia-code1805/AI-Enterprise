import { Component, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { InboxCount } from '../approvals/inbox-count';
import { AuthService } from '../auth/auth.service';
import { AppBootstrap } from '../bootstrap/app-bootstrap';
import { SessionStore } from '../session/session.store';
import { UpdatesService } from '../updates/updates.service';
import { APP_MODULES, MepModuleInfo } from './app-module';
import { Shell } from './shell';

const TENANT = '0193a000-0000-7000-8000-00000000000a';

const MODULES: readonly MepModuleInfo[] = [
  { code: 'accounting', label: 'Kế toán', icon: 'pi pi-calculator', phase: 1 },
  { code: 'sales', label: 'Bán hàng', icon: 'pi pi-shopping-cart', phase: 2 },
];

@Component({ template: '<p data-testid="content">Nội dung</p>' })
class Content {}

describe('Shell', () => {
  const status = signal<'idle' | 'loading' | 'ready' | 'error'>('ready');
  const displayName = signal<string | null>('Nhân viên bán hàng A');
  const tenantId = signal<string | null>(TENANT);
  const tenantName = signal<string | null>(null);
  const allowed = signal<readonly string[]>(['sales']);
  const waiting = signal<string | null>(null);
  const connectionLost = signal(false);
  const authenticated = signal(true);
  const loggingOut = signal(false);
  const logoutFailed = signal(false);
  const logout = vi.fn(() => Promise.resolve());
  const retryLogin = vi.fn();
  const reloadSession = vi.fn(() => Promise.resolve());

  let harness: RouterTestingHarness;

  beforeEach(async () => {
    status.set('ready');
    displayName.set('Nhân viên bán hàng A');
    tenantId.set(TENANT);
    tenantName.set(null);
    allowed.set(['sales']);
    waiting.set(null);
    connectionLost.set(false);
    authenticated.set(true);
    loggingOut.set(false);
    logoutFailed.set(false);
    logout.mockClear();
    retryLogin.mockClear();
    reloadSession.mockClear();
    TestBed.configureTestingModule({
      providers: [
        provideRouter([
          {
            path: '',
            component: Shell,
            data: { breadcrumb: 'Trang chủ' },
            children: [
              { path: '', pathMatch: 'full', component: Content },
              {
                path: 'sales',
                data: { menu: 'sales', breadcrumb: 'Bán hàng' },
                children: [{ path: '', component: Content }],
              },
            ],
          },
        ]),
        { provide: APP_MODULES, useValue: MODULES },
        {
          provide: SessionStore,
          useValue: {
            status,
            displayName,
            tenantId,
            tenantName,
            canAnyInModule: (module: string) => allowed().includes(module),
            can: () => false,
            canEverywhere: () => false,
          },
        },
        {
          provide: AuthService,
          useValue: { logout, retryLogin, isAuthenticated: authenticated, loggingOut, logoutFailed },
        },
        { provide: UpdatesService, useValue: { connectionLost } },
        { provide: InboxCount, useValue: { isApprover: () => allowed().includes('sales'), text: waiting } },
        { provide: AppBootstrap, useValue: { reloadSession } },
      ],
    });
    harness = await RouterTestingHarness.create();
    await harness.navigateByUrl('/');
  });

  const root = () => harness.routeNativeElement as HTMLElement;
  const text = (testId: string) => root().querySelector(`[data-testid="${testId}"]`);

  it('chưa có tên doanh nghiệp thì header hiện mã tenant rút gọn (8 ký tự đầu … 4 ký tự cuối) và title là mã đầy đủ', () => {
    const tenant = text('tenant');
    expect(tenant?.textContent?.trim()).toBe('0193a000…000a');
    expect(tenant?.getAttribute('title')).toBe(TENANT);
  });

  it('có tên doanh nghiệp thì header hiện tên đó, title vẫn là mã đầy đủ', () => {
    tenantName.set('Công ty Hoa Sen');
    harness.detectChanges();
    const tenant = text('tenant');
    expect(tenant?.textContent?.trim()).toBe('Công ty Hoa Sen');
    expect(tenant?.getAttribute('title')).toBe(TENANT);
  });

  it('header hiện tên hiển thị của người dùng từ SessionStore', () => {
    expect(text('user-name')?.textContent?.trim()).toBe('Nhân viên bán hàng A');
    displayName.set('Trưởng phòng B');
    harness.detectChanges();
    expect(text('user-name')?.textContent?.trim()).toBe('Trưởng phòng B');
  });

  it('tên hiển thị hay tenant chưa có thì không hiện chữ "null"', () => {
    displayName.set(null);
    tenantId.set(null);
    harness.detectChanges();
    expect(root().textContent).not.toContain('null');
  });

  it('nút "Đăng xuất" gọi AuthService.logout() một lần', () => {
    const button = Array.from(root().querySelectorAll('button')).find((b) => b.textContent?.trim() === 'Đăng xuất');
    expect(button).toBeDefined();
    button?.click();
    expect(logout).toHaveBeenCalledTimes(1);
  });

  it('menu chỉ có phân hệ được phép, trỏ tới /sales', () => {
    const links = Array.from(root().querySelectorAll('nav[aria-label="Menu chính"] a'));
    expect(links.map((a) => a.textContent?.trim())).toEqual(['Trang chủ', 'Chờ duyệt', 'Bán hàng']);
    expect(links[2]?.getAttribute('href')).toBe('/sales');
  });

  it('có việc chờ duyệt thì menu hiện số, kèm chữ cho trình đọc màn hình', () => {
    waiting.set('3');
    harness.detectChanges();
    expect(text('nav-badge')?.textContent?.trim()).toBe('3 việc đang chờ');
  });

  it('màn hình hẹp: nút "Menu" mở và đóng menu, chuyển trang xong thì menu tự đóng', async () => {
    const toggle = root().querySelector<HTMLButtonElement>('button[aria-controls="mep-shell-side"]');
    const open = () => root().querySelector('#mep-shell-side')?.classList.contains('mep-shell-side-open');
    expect(toggle?.getAttribute('aria-expanded')).toBe('false');
    toggle?.click();
    harness.detectChanges();
    expect(toggle?.getAttribute('aria-expanded')).toBe('true');
    expect(open()).toBe(true);
    await harness.navigateByUrl('/sales');
    harness.detectChanges();
    expect(open()).toBe(false);
  });

  it('không có quyền nào: chỉ có Trang chủ', () => {
    allowed.set([]);
    harness.detectChanges();
    const links = Array.from(root().querySelectorAll('nav[aria-label="Menu chính"] a'));
    expect(links.map((a) => a.textContent?.trim())).toEqual(['Trang chủ']);
  });

  it('breadcrumb theo data của route: ở /sales là Trang chủ rồi Bán hàng', async () => {
    await harness.navigateByUrl('/sales');
    const crumb = root().querySelector('nav[aria-label="Đường dẫn"]');
    expect(Array.from(crumb?.querySelectorAll('li') ?? []).map((li) => li.textContent?.trim())).toEqual([
      'Trang chủ',
      'Bán hàng',
    ]);
    expect(crumb?.querySelector('[aria-current="page"]')?.textContent?.trim()).toBe('Bán hàng');
  });

  it('nội dung route con hiện trong vùng chính', () => {
    expect(root().querySelector('main [data-testid="content"]')).not.toBeNull();
  });

  it('mất kết nối (connectionLost) hiện băng báo, hết mất thì ẩn', () => {
    expect(text('connection-lost')).toBeNull();
    connectionLost.set(true);
    harness.detectChanges();
    expect(text('connection-lost')?.textContent).toContain('Mất kết nối tới máy chủ');
    connectionLost.set(false);
    harness.detectChanges();
    expect(text('connection-lost')).toBeNull();
  });

  it('phiên đang tải: hiện "Đang tải", chưa có header người dùng', () => {
    status.set('loading');
    harness.detectChanges();
    expect(text('session-loading')).not.toBeNull();
    expect(text('user-name')).toBeNull();
    expect(root().querySelector('main [data-testid="content"]')).toBeNull();
  });

  it('phiên lỗi: hiện thông báo và nút "Tải lại" gọi bootstrap.reloadSession()', () => {
    status.set('error');
    harness.detectChanges();
    expect(text('session-error')).not.toBeNull();
    const retry = Array.from(root().querySelectorAll('button')).find((b) => b.textContent?.trim() === 'Tải lại');
    retry?.click();
    expect(reloadSession).toHaveBeenCalledTimes(1);
  });

  it('phiên đang tải: có nút "Đăng xuất" (đổi tài khoản khi /api/me treo)', () => {
    status.set('loading');
    harness.detectChanges();
    const button = Array.from(root().querySelectorAll('button')).find((b) => b.textContent?.trim() === 'Đăng xuất');
    expect(button).toBeDefined();
    button?.click();
    expect(logout).toHaveBeenCalledTimes(1);
  });

  it('phiên lỗi: có nút "Đăng xuất" bên cạnh "Tải lại"', () => {
    status.set('error');
    harness.detectChanges();
    const button = Array.from(root().querySelectorAll('button')).find((b) => b.textContent?.trim() === 'Đăng xuất');
    expect(button).toBeDefined();
    button?.click();
    expect(logout).toHaveBeenCalledTimes(1);
  });

  describe('mất phiên đăng nhập giữa chừng', () => {
    /** Mô phỏng AppBootstrap: mất đăng nhập thì xóa phiên (status idle). */
    const loseSession = () => {
      authenticated.set(false);
      status.set('idle');
      harness.detectChanges();
    };

    it('đang ở shell, isAuthenticated true thành false: hiện "Phiên đăng nhập đã kết thúc", không kẹt "Đang tải"', () => {
      loseSession();
      expect(text('session-ended')?.textContent).toContain('Phiên đăng nhập đã kết thúc');
      expect(text('session-loading')).toBeNull();
      expect(text('user-name')).toBeNull();
    });

    it('nút "Đăng nhập lại" gọi retryLogin với URL đang xem (giữ nguyên chỗ đang làm)', async () => {
      await harness.navigateByUrl('/sales');
      loseSession();
      const button = Array.from(root().querySelectorAll('button')).find(
        (b) => b.textContent?.trim() === 'Đăng nhập lại',
      );
      expect(button).toBeDefined();
      button?.click();
      expect(retryLogin).toHaveBeenCalledExactlyOnceWith('/sales');
    });

    it('đăng xuất chủ động (loggingOut): không hiện panel và không chạy đăng nhập chồng lên end_session', () => {
      loggingOut.set(true);
      loseSession();
      expect(text('session-ended')).toBeNull();
      expect(retryLogin).not.toHaveBeenCalled();
      expect(root().textContent).toContain('Đang đăng xuất');
    });

    it('đăng xuất không xong (logoutFailed): không kẹt "Đang đăng xuất", có "Thử đăng xuất lại" và "Đăng nhập lại"', async () => {
      await harness.navigateByUrl('/sales');
      loseSession();
      logoutFailed.set(true);
      harness.detectChanges();
      expect(text('logout-failed')?.textContent).toContain('Không đăng xuất được');
      expect(root().textContent).not.toContain('Đang đăng xuất');
      const find = (label: string) =>
        Array.from(root().querySelectorAll('button')).find((b) => b.textContent?.trim() === label);
      find('Thử đăng xuất lại')?.click();
      expect(logout).toHaveBeenCalledTimes(1);
      find('Đăng nhập lại')?.click();
      expect(retryLogin).toHaveBeenCalledExactlyOnceWith('/sales');
    });

    it('logoutFailed khi vẫn còn đăng nhập (logoff treo, chưa xóa token) cũng hiện panel lỗi, không phải menu', () => {
      logoutFailed.set(true);
      harness.detectChanges();
      expect(text('logout-failed')).not.toBeNull();
      expect(text('user-name')).toBeNull();
    });

    it('còn đăng nhập thì không có panel', () => {
      expect(text('session-ended')).toBeNull();
    });
  });

  it('shell không chứa mep-notify-host (nơi duy nhất là component gốc)', () => {
    expect(root().querySelector('mep-notify-host')).toBeNull();
  });
});
