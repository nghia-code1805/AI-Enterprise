import { Component, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { AuthService } from '../auth/auth.service';
import { AppBootstrap } from '../bootstrap/app-bootstrap';
import { SessionStore } from '../session/session.store';
import { UpdatesService } from '../updates/updates.service';
import { APP_MODULES, AppModule } from './app-module';
import { Shell } from './shell';

const TENANT = '0193a000-0000-7000-8000-00000000000a';

const MODULES: readonly AppModule[] = [
  { code: 'accounting', label: 'Kế toán', icon: 'pi pi-calculator', phase: 1 },
  { code: 'sales', label: 'Bán hàng', icon: 'pi pi-shopping-cart', phase: 2 },
];

@Component({ template: '<p data-testid="content">Nội dung</p>' })
class Content {}

describe('Shell', () => {
  const status = signal<'idle' | 'loading' | 'ready' | 'error'>('ready');
  const displayName = signal<string | null>('Nhân viên bán hàng A');
  const tenantId = signal<string | null>(TENANT);
  const allowed = signal<readonly string[]>(['sales']);
  const connectionLost = signal(false);
  const logout = vi.fn(() => Promise.resolve());
  const reloadSession = vi.fn(() => Promise.resolve());

  let harness: RouterTestingHarness;

  beforeEach(async () => {
    status.set('ready');
    displayName.set('Nhân viên bán hàng A');
    tenantId.set(TENANT);
    allowed.set(['sales']);
    connectionLost.set(false);
    logout.mockClear();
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
            canAnyInModule: (module: string) => allowed().includes(module),
          },
        },
        { provide: AuthService, useValue: { logout } },
        { provide: UpdatesService, useValue: { connectionLost } },
        { provide: AppBootstrap, useValue: { reloadSession } },
      ],
    });
    harness = await RouterTestingHarness.create();
    await harness.navigateByUrl('/');
  });

  const root = () => harness.routeNativeElement as HTMLElement;
  const text = (testId: string) => root().querySelector(`[data-testid="${testId}"]`);

  it('header hiện mã tenant rút gọn (8 ký tự đầu … 4 ký tự cuối) và title là mã đầy đủ', () => {
    const tenant = text('tenant');
    expect(tenant?.textContent?.trim()).toBe('0193a000…000a');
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
    expect(links.map((a) => a.textContent?.trim())).toEqual(['Bán hàng']);
    expect(links[0]?.getAttribute('href')).toBe('/sales');
  });

  it('không có quyền nào: không dựng menu', () => {
    allowed.set([]);
    harness.detectChanges();
    expect(root().querySelector('nav[aria-label="Menu chính"]')).toBeNull();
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

  it('shell không chứa mep-notify-host (nơi duy nhất là component gốc)', () => {
    expect(root().querySelector('mep-notify-host')).toBeNull();
  });
});
