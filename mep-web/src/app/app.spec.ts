import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { provideMepUi } from '@ui';
import { NEVER } from 'rxjs';
import { ApiClient } from './api/api-client';
import { App } from './app';
import { MODULE_CATALOG } from './app.modules';
import { routes } from './app.routes';
import { InboxCount } from './core/approvals/inbox-count';
import { AuthService } from './core/auth/auth.service';
import { AppBootstrap } from './core/bootstrap/app-bootstrap';
import { APP_MODULES } from './core/layout/app-module';
import { SessionStore } from './core/session/session.store';
import { UpdatesService } from './core/updates/updates.service';

describe('App', () => {
  beforeEach(async () => {
    // PrimeNG 22 cảnh báo thiếu khóa giấy phép ở console; test không kiểm điều đó.
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
    await TestBed.configureTestingModule({
      imports: [App],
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
            canAnyInModule: () => false,
            can: () => false,
            canEverywhere: () => false,
          },
        },
        {
          provide: AuthService,
          useValue: {
            isAuthenticated: signal(true),
            loginError: signal(false),
            redirectingToLogin: signal(false),
            loggingOut: signal(false),
            logoutFailed: signal(false),
            logout: vi.fn(),
            login: vi.fn(),
          },
        },
        { provide: UpdatesService, useValue: { connectionLost: signal(false), watchAny: () => () => undefined } },
        { provide: InboxCount, useValue: { isApprover: () => false, text: () => null } },
        { provide: ApiClient, useValue: { get: () => NEVER } },
        { provide: AppBootstrap, useValue: { reloadSession: vi.fn() } },
      ],
    }).compileComponents();
  });

  afterEach(() => {
    vi.restoreAllMocks();
    document.body.replaceChildren();
  });

  it('khởi tạo được component gốc', () => {
    const fixture = TestBed.createComponent(App);
    expect(fixture.componentInstance).toBeTruthy();
  });

  it('chứa vùng hiển thị của router', async () => {
    const fixture = TestBed.createComponent(App);
    await fixture.whenStable();
    expect((fixture.nativeElement as HTMLElement).querySelector('router-outlet')).not.toBeNull();
  });

  it('có đúng một mep-notify-host, dựng ngay lúc khởi động (trước mọi điều hướng)', async () => {
    const fixture = TestBed.createComponent(App);
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).querySelectorAll('mep-notify-host')).toHaveLength(1);
  });

  it('vẫn đúng một mep-notify-host sau khi vào shell và sang trang khác, kể cả trang ngoài shell', async () => {
    const fixture = TestBed.createComponent(App);
    const harness = await RouterTestingHarness.create();
    fixture.detectChanges();
    const count = () => (fixture.nativeElement as HTMLElement).querySelectorAll('mep-notify-host').length;
    await harness.navigateByUrl('/');
    expect(count()).toBe(1);
    await harness.navigateByUrl('/khong-co-trang-nay');
    expect(count()).toBe(1);
    await harness.navigateByUrl('/dang-nhap-loi');
    expect(count()).toBe(1);
  });
});
