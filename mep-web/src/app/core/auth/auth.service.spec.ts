import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { OidcSecurityService } from 'angular-auth-oidc-client';
import { Observable, of, throwError } from 'rxjs';
import { AuthService, RETURN_URL_KEY, safeReturnUrl } from './auth.service';

interface FakeOidc {
  authenticated: ReturnType<typeof signal<{ isAuthenticated: boolean }>>;
  checkAuth: ReturnType<typeof vi.fn>;
  authorize: ReturnType<typeof vi.fn>;
  logoffAndRevokeTokens: ReturnType<typeof vi.fn>;
  logoff: ReturnType<typeof vi.fn>;
  logoffLocal: ReturnType<typeof vi.fn>;
  getAccessToken: ReturnType<typeof vi.fn>;
}

function fakeOidc(): FakeOidc {
  return {
    authenticated: signal({ isAuthenticated: false }),
    checkAuth: vi.fn(() => of({ isAuthenticated: false })),
    authorize: vi.fn(),
    logoffAndRevokeTokens: vi.fn(() => of(null)),
    logoff: vi.fn(() => of(null)),
    logoffLocal: vi.fn(),
    getAccessToken: vi.fn(() => of('tok')),
  };
}

describe('safeReturnUrl', () => {
  it.each(['/', '/sales', '/sales/orders?page=2#top', '/a/b%20c'])('nhận đường dẫn nội bộ %s', (value) => {
    expect(safeReturnUrl(value)).toBe(value);
  });

  it.each([
    'https://evil.test/x',
    'http://localhost:4200/sales',
    '//evil.test/x',
    '///evil.test',
    '/\\evil.test',
    '\\\\evil.test',
    'javascript:alert(1)',
    'data:text/html,x',
    'sales',
    '',
    '/\t/evil.test',
    '/\n/evil.test',
    '/ok\u0000',
    ' /sales',
    '/sales ',
  ])('từ chối %j (chống open redirect)', (value) => {
    expect(safeReturnUrl(value)).toBe('/');
  });

  it.each([null, undefined, 42, {}, ['/sales']])('từ chối giá trị không phải chuỗi %j', (value) => {
    expect(safeReturnUrl(value)).toBe('/');
  });
});

describe('AuthService', () => {
  let oidc: FakeOidc;
  let service: AuthService;
  let navigate: ReturnType<typeof vi.spyOn>;

  beforeEach(() => {
    sessionStorage.clear();
    oidc = fakeOidc();
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: OidcSecurityService, useValue: oidc }],
    });
    service = TestBed.inject(AuthService);
    navigate = vi.spyOn(TestBed.inject(Router), 'navigateByUrl').mockResolvedValue(true);
  });

  afterEach(() => {
    vi.restoreAllMocks();
    sessionStorage.clear();
  });

  it('isAuthenticated theo trạng thái của thư viện và cập nhật khi đổi', () => {
    expect(service.isAuthenticated()).toBe(false);
    oidc.authenticated.set({ isAuthenticated: true });
    expect(service.isAuthenticated()).toBe(true);
  });

  it('accessToken lấy từ thư viện', async () => {
    const value = await new Promise<string>((resolve) => service.accessToken().subscribe(resolve));
    expect(value).toBe('tok');
  });

  describe('login', () => {
    it('lưu returnUrl vào sessionStorage rồi chuyển sang Keycloak', () => {
      service.login('/sales');
      expect(sessionStorage.getItem(RETURN_URL_KEY)).toBe('/sales');
      expect(oidc.authorize).toHaveBeenCalledTimes(1);
    });

    it('không có returnUrl: xóa returnUrl cũ còn sót', () => {
      sessionStorage.setItem(RETURN_URL_KEY, '/cu');
      service.login();
      expect(sessionStorage.getItem(RETURN_URL_KEY)).toBeNull();
      expect(oidc.authorize).toHaveBeenCalledTimes(1);
    });

    it.each(['https://evil.test', '//evil.test/x', 'javascript:alert(1)', '/\\evil.test'])(
      'returnUrl độc hại %s không được lưu',
      (value) => {
        sessionStorage.setItem(RETURN_URL_KEY, '/cu');
        service.login(value);
        expect(sessionStorage.getItem(RETURN_URL_KEY)).toBeNull();
        expect(oidc.authorize).toHaveBeenCalledTimes(1);
      },
    );

    it('sessionStorage ném lỗi (chế độ riêng tư, bị chặn): vẫn chuyển sang Keycloak', () => {
      vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
        throw new DOMException('đầy', 'QuotaExceededError');
      });
      vi.spyOn(Storage.prototype, 'removeItem').mockImplementation(() => {
        throw new DOMException('chặn', 'SecurityError');
      });
      expect(() => service.login('/sales')).not.toThrow();
      expect(oidc.authorize).toHaveBeenCalledTimes(1);
    });
  });

  describe('init', () => {
    it('sau callback đăng nhập về returnUrl đã lưu và xóa nó (dùng một lần)', async () => {
      sessionStorage.setItem(RETURN_URL_KEY, '/sales/orders');
      oidc.checkAuth.mockReturnValue(of({ isAuthenticated: true }));
      await service.init();
      expect(navigate).toHaveBeenCalledExactlyOnceWith('/sales/orders');
      expect(sessionStorage.getItem(RETURN_URL_KEY)).toBeNull();

      await service.init();
      expect(navigate).toHaveBeenCalledTimes(1);
    });

    it('đã đăng nhập nhưng không có returnUrl: không điều hướng', async () => {
      oidc.checkAuth.mockReturnValue(of({ isAuthenticated: true }));
      await service.init();
      expect(navigate).not.toHaveBeenCalled();
    });

    it('returnUrl là "/" thì không điều hướng thừa', async () => {
      sessionStorage.setItem(RETURN_URL_KEY, '/');
      oidc.checkAuth.mockReturnValue(of({ isAuthenticated: true }));
      await service.init();
      expect(navigate).not.toHaveBeenCalled();
    });

    it('chưa đăng nhập: không điều hướng', async () => {
      sessionStorage.setItem(RETURN_URL_KEY, '/sales');
      await service.init();
      expect(navigate).not.toHaveBeenCalled();
    });

    it.each(['https://evil.test/x', '//evil.test/x', 'javascript:alert(1)', '/\\evil.test', 'sales'])(
      'returnUrl độc hại %s đã nằm sẵn trong sessionStorage bị bỏ qua (về "/"), và bị xóa',
      async (value) => {
        sessionStorage.setItem(RETURN_URL_KEY, value);
        oidc.checkAuth.mockReturnValue(of({ isAuthenticated: true }));
        await service.init();
        expect(navigate).not.toHaveBeenCalled();
        expect(sessionStorage.getItem(RETURN_URL_KEY)).toBeNull();
      },
    );

    it('checkAuth lỗi: không ném ra ngoài (ứng dụng vẫn khởi động), không điều hướng, xóa returnUrl', async () => {
      const error = vi.spyOn(console, 'error').mockImplementation(() => undefined);
      sessionStorage.setItem(RETURN_URL_KEY, '/sales');
      oidc.checkAuth.mockReturnValue(throwError(() => new Error('code=SECRET&state=abc')));
      await expect(service.init()).resolves.toBeUndefined();
      expect(navigate).not.toHaveBeenCalled();
      expect(sessionStorage.getItem(RETURN_URL_KEY)).toBeNull();
      const logged = JSON.stringify(error.mock.calls);
      expect(logged).not.toContain('SECRET');
      expect(logged).toMatch(/đăng nhập/);
    });

    it('sessionStorage ném lỗi khi đọc: init vẫn chạy, không điều hướng', async () => {
      vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => {
        throw new DOMException('chặn', 'SecurityError');
      });
      oidc.checkAuth.mockReturnValue(of({ isAuthenticated: true }));
      await expect(service.init()).resolves.toBeUndefined();
      expect(navigate).not.toHaveBeenCalled();
    });
  });

  describe('logout', () => {
    it('thu hồi token rồi đăng xuất khỏi Keycloak (logoffAndRevokeTokens), xóa returnUrl', async () => {
      sessionStorage.setItem(RETURN_URL_KEY, '/sales');
      await service.logout();
      expect(oidc.logoffAndRevokeTokens).toHaveBeenCalledTimes(1);
      expect(oidc.logoff).not.toHaveBeenCalled();
      expect(oidc.logoffLocal).not.toHaveBeenCalled();
      expect(sessionStorage.getItem(RETURN_URL_KEY)).toBeNull();
    });

    it('thu hồi lỗi (thư viện ném trước khi đăng xuất): vẫn đăng xuất khỏi Keycloak bằng logoff', async () => {
      vi.spyOn(console, 'error').mockImplementation(() => undefined);
      oidc.logoffAndRevokeTokens.mockReturnValue(throwError(() => new Error('revoke token failed')));
      await service.logout();
      expect(oidc.logoff).toHaveBeenCalledTimes(1);
      expect(oidc.logoffLocal).not.toHaveBeenCalled();
    });

    it('cả hai đều lỗi: xóa phiên cục bộ, không ném lỗi', async () => {
      vi.spyOn(console, 'error').mockImplementation(() => undefined);
      oidc.logoffAndRevokeTokens.mockReturnValue(throwError(() => new Error('a')));
      oidc.logoff.mockReturnValue(throwError(() => new Error('b')) as Observable<unknown>);
      await expect(service.logout()).resolves.toBeUndefined();
      expect(oidc.logoffLocal).toHaveBeenCalledTimes(1);
    });
  });
});
