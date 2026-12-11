import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { OidcSecurityService } from 'angular-auth-oidc-client';
import { NEVER, Observable, Subject, of, throwError } from 'rxjs';
import {
  AUTO_LOGIN_AT_KEY,
  AUTO_LOGIN_WINDOW_MS,
  AuthService,
  LOGIN_FAILED_AT_KEY,
  NOW_MS,
  LOGOUT_WAIT_MS,
  REDIRECT_WAIT_MS,
  RETURN_URL_KEY,
  cleanReturnUrl,
  isAuthCallbackUrl,
  safeReturnUrl,
} from './auth.service';

interface FakeOidc {
  authenticated: ReturnType<typeof signal<{ isAuthenticated: boolean }>>;
  checkAuth: ReturnType<typeof vi.fn>;
  authorize: ReturnType<typeof vi.fn>;
  logoffAndRevokeTokens: ReturnType<typeof vi.fn>;
  logoff: ReturnType<typeof vi.fn>;
  logoffLocal: ReturnType<typeof vi.fn>;
  getAccessToken: ReturnType<typeof vi.fn>;
  forceRefreshSession: ReturnType<typeof vi.fn>;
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
    forceRefreshSession: vi.fn(() => of({ isAuthenticated: true })),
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

  let nowMs = 1_800_000_000_000;

  /** Dựng lại service như một lần nạp trang mới: `sessionStorage` giữ nguyên, bộ nhớ (TestBed) thì mới. */
  function loadPage(): void {
    TestBed.resetTestingModule();
    oidc = fakeOidc();
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: OidcSecurityService, useValue: oidc },
        { provide: NOW_MS, useValue: () => nowMs },
      ],
    });
    service = TestBed.inject(AuthService);
    navigate = vi.spyOn(TestBed.inject(Router), 'navigateByUrl').mockResolvedValue(true);
  }

  /** Đặt URL của trang như Keycloak vừa chuyển về. */
  function visit(url: string): void {
    window.history.replaceState({}, '', url);
  }

  beforeEach(() => {
    sessionStorage.clear();
    nowMs = 1_800_000_000_000;
    visit('/');
    loadPage();
  });

  afterEach(() => {
    vi.restoreAllMocks();
    sessionStorage.clear();
    visit('/');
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

  describe('refreshSession', () => {
    it('làm mới thành công (thư viện báo còn đăng nhập) thì trả true', async () => {
      oidc.forceRefreshSession.mockReturnValue(of({ isAuthenticated: true }));
      expect(await service.refreshSession()).toBe(true);
      expect(oidc.forceRefreshSession).toHaveBeenCalledTimes(1);
    });

    it('thư viện báo hết đăng nhập (refresh token bị từ chối) thì trả false', async () => {
      oidc.forceRefreshSession.mockReturnValue(of({ isAuthenticated: false }));
      expect(await service.refreshSession()).toBe(false);
    });

    it('lỗi (mạng, timeout) thì trả false, không ném và không lộ nội dung lỗi', async () => {
      oidc.forceRefreshSession.mockReturnValue(throwError(() => new Error('refresh_token=SECRET')));
      expect(await service.refreshSession()).toBe(false);
    });

    it('observable hoàn tất mà không phát giá trị cũng là false', async () => {
      oidc.forceRefreshSession.mockReturnValue(new Observable<never>((subscriber) => subscriber.complete()));
      expect(await service.refreshSession()).toBe(false);
    });

    it('nhiều lời gọi đồng thời dùng chung một lần làm mới; xong rồi gọi tiếp thì làm mới lại', async () => {
      let resolve: (value: { isAuthenticated: boolean }) => void = () => undefined;
      oidc.forceRefreshSession.mockReturnValue(
        new Observable((subscriber) => {
          resolve = (value) => {
            subscriber.next(value);
            subscriber.complete();
          };
        }),
      );
      const first = service.refreshSession();
      const second = service.refreshSession();
      expect(oidc.forceRefreshSession).toHaveBeenCalledTimes(1);
      resolve({ isAuthenticated: true });
      expect(await Promise.all([first, second])).toEqual([true, true]);

      oidc.forceRefreshSession.mockReturnValue(of({ isAuthenticated: true }));
      await service.refreshSession();
      expect(oidc.forceRefreshSession).toHaveBeenCalledTimes(2);
    });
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

  describe('đăng xuất không kẹt', () => {
    afterEach(() => vi.useRealTimers());

    it('logoff từ chối (cả hai đường): loggingOut tắt, logoutFailed bật ngay khi xong', async () => {
      vi.spyOn(console, 'error').mockImplementation(() => undefined);
      oidc.logoffAndRevokeTokens.mockReturnValue(throwError(() => new Error('a')));
      oidc.logoff.mockReturnValue(throwError(() => new Error('b')) as Observable<unknown>);
      await service.logout();
      expect(service.loggingOut()).toBe(false);
      expect(service.logoutFailed()).toBe(true);
      expect(oidc.logoffLocal).toHaveBeenCalledTimes(1);
    });

    it('logoff treo quá LOGOUT_WAIT_MS: loggingOut tắt, logoutFailed bật', async () => {
      vi.useFakeTimers();
      oidc.logoffAndRevokeTokens.mockReturnValue(NEVER);
      void service.logout();
      await vi.advanceTimersByTimeAsync(LOGOUT_WAIT_MS - 1);
      expect(service.loggingOut()).toBe(true);
      expect(service.logoutFailed()).toBe(false);
      await vi.advanceTimersByTimeAsync(2);
      expect(service.loggingOut()).toBe(false);
      expect(service.logoutFailed()).toBe(true);
    });

    it('logoff thành công: vẫn đang đăng xuất (chờ trang chuyển) tới hết LOGOUT_WAIT_MS', async () => {
      vi.useFakeTimers();
      await service.logout();
      expect(service.loggingOut()).toBe(true);
      expect(service.logoutFailed()).toBe(false);
      await vi.advanceTimersByTimeAsync(LOGOUT_WAIT_MS - 1);
      expect(service.loggingOut()).toBe(true);
      await vi.advanceTimersByTimeAsync(2); // trang không chuyển: không kẹt nữa
      expect(service.loggingOut()).toBe(false);
      expect(service.logoutFailed()).toBe(true);
    });

    it('thử lại: xóa logoutFailed, loggingOut bật lại và hạn mới tính từ lần thử', async () => {
      vi.useFakeTimers();
      oidc.logoffAndRevokeTokens.mockReturnValue(NEVER);
      void service.logout();
      await vi.advanceTimersByTimeAsync(LOGOUT_WAIT_MS + 1);
      expect(service.logoutFailed()).toBe(true);
      void service.logout();
      expect(service.logoutFailed()).toBe(false);
      expect(service.loggingOut()).toBe(true);
      await vi.advanceTimersByTimeAsync(LOGOUT_WAIT_MS - 1);
      expect(service.loggingOut()).toBe(true);
    });

    it('logoutFailed false khi mới dựng', () => {
      expect(service.logoutFailed()).toBe(false);
    });
  });

  describe('đăng xuất lần sau không bị lần trước đè', () => {
    afterEach(() => vi.useRealTimers());

    it('bấm đôi: lần thứ hai bị bỏ qua, chỉ một lần thu hồi', async () => {
      oidc.logoffAndRevokeTokens.mockReturnValue(NEVER);
      void service.logout();
      void service.logout();
      expect(oidc.logoffAndRevokeTokens).toHaveBeenCalledTimes(1);
    });

    it('lần A từ chối muộn khi lần B đang chờ: trạng thái của B nguyên vẹn', async () => {
      vi.useFakeTimers();
      vi.spyOn(console, 'error').mockImplementation(() => undefined);
      const lateA = new Subject<null>();
      oidc.logoffAndRevokeTokens.mockReturnValueOnce(lateA).mockReturnValueOnce(NEVER);
      oidc.logoff.mockReturnValue(throwError(() => new Error('x')) as Observable<unknown>);
      void service.logout(); // A
      await vi.advanceTimersByTimeAsync(LOGOUT_WAIT_MS + 1);
      expect(service.logoutFailed()).toBe(true);
      void service.logout(); // B ("Thử đăng xuất lại")
      expect(service.loggingOut()).toBe(true);
      expect(service.logoutFailed()).toBe(false);
      lateA.error(new Error('muộn')); // A kết thúc lỗi sau khi B đã bắt đầu
      await vi.advanceTimersByTimeAsync(0);
      expect(service.loggingOut()).toBe(true);
      expect(service.logoutFailed()).toBe(false);
      await vi.advanceTimersByTimeAsync(LOGOUT_WAIT_MS - 1); // hạn của B không bị A xóa
      expect(service.loggingOut()).toBe(true);
      await vi.advanceTimersByTimeAsync(2);
      expect(service.logoutFailed()).toBe(true);
    });

    it('đang đăng xuất thì login() tự động không chuyển sang Keycloak (không chạy đua với end_session)', () => {
      oidc.logoffAndRevokeTokens.mockReturnValue(NEVER);
      void service.logout();
      expect(service.login('/sales')).toBe(true);
      expect(oidc.authorize).not.toHaveBeenCalled();
    });
  });

  describe('redirectingToLogin tự tắt', () => {
    afterEach(() => vi.useRealTimers());

    it('hết REDIRECT_WAIT_MS mà trang vẫn còn (authorize lỗi âm thầm): cờ tắt', async () => {
      vi.useFakeTimers();
      service.login('/sales');
      expect(service.redirectingToLogin()).toBe(true);
      await vi.advanceTimersByTimeAsync(REDIRECT_WAIT_MS - 1);
      expect(service.redirectingToLogin()).toBe(true);
      await vi.advanceTimersByTimeAsync(2);
      expect(service.redirectingToLogin()).toBe(false);
    });

    it('authorize() ném đồng bộ: cờ tắt ngay và báo loginError (không kẹt "đang chuyển")', () => {
      vi.spyOn(console, 'error').mockImplementation(() => undefined);
      oidc.authorize.mockImplementation(() => {
        throw new Error('không tải được well-known');
      });
      expect(() => service.login('/sales')).not.toThrow();
      expect(service.redirectingToLogin()).toBe(false);
      expect(service.loginError()).toBe(true);
    });

    it('stepUp() chuyển sang Keycloak kèm acr_values và max_age, bỏ qua cửa sổ chống lặp, nhớ trang để quay về', () => {
      service.login('/sales');
      oidc.authorize.mockClear();
      service.stepUp('/sales/orders?page=2', 'mep-mfa', 900);
      expect(oidc.authorize).toHaveBeenCalledWith(undefined, {
        customParams: { acr_values: 'mep-mfa', max_age: '900' },
      });
      expect(sessionStorage.getItem(RETURN_URL_KEY)).toBe('/sales/orders?page=2');
    });

    it('retryLogin() đặt lại hạn: hạn của lần trước không tắt cờ của lần sau', async () => {
      vi.useFakeTimers();
      service.login('/sales');
      await vi.advanceTimersByTimeAsync(REDIRECT_WAIT_MS - 1000);
      service.retryLogin('/sales');
      await vi.advanceTimersByTimeAsync(2000);
      expect(service.redirectingToLogin()).toBe(true);
      await vi.advanceTimersByTimeAsync(REDIRECT_WAIT_MS);
      expect(service.redirectingToLogin()).toBe(false);
    });
  });

  describe('redirectingToLogin', () => {
    it('false khi mới dựng; true từ lúc login() chuyển sang Keycloak (trang đang rời đi)', () => {
      expect(service.redirectingToLogin()).toBe(false);
      service.login('/sales');
      expect(service.redirectingToLogin()).toBe(true);
    });

    it('login() bị chặn bởi cửa sổ chống lặp thì không đặt cờ (không có gì đang rời đi)', () => {
      service.login('/sales');
      loadPage(); // nạp lại trang: mốc tự động còn trong sessionStorage, bộ nhớ thì mới
      expect(service.login('/sales')).toBe(false);
      expect(service.redirectingToLogin()).toBe(false);
    });

    it('hết thời gian chờ rời trang mà vẫn còn đây thì tắt cờ (authorize() đã lỗi âm thầm)', () => {
      service.login('/sales');
      nowMs += REDIRECT_WAIT_MS + 1;
      service.login('/sales');
      expect(service.redirectingToLogin()).toBe(false);
    });

    it('retryLogin() (nút của người dùng) cũng đặt cờ', () => {
      service.retryLogin('/sales');
      expect(service.redirectingToLogin()).toBe(true);
    });
  });

  describe('init', () => {
    it('sau callback đăng nhập về returnUrl đã lưu và xóa nó (dùng một lần)', async () => {
      sessionStorage.setItem(RETURN_URL_KEY, '/sales/orders');
      oidc.checkAuth.mockReturnValue(of({ isAuthenticated: true }));
      await service.init();
      expect(navigate).toHaveBeenCalledExactlyOnceWith('/sales/orders', { replaceUrl: true });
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
    it('loggingOut false khi mới dựng; true ngay khi bắt đầu đăng xuất (kể cả khi đã xong: trang sắp rời đi)', async () => {
      expect(service.loggingOut()).toBe(false);
      const done = service.logout();
      expect(service.loggingOut()).toBe(true);
      await done;
      expect(service.loggingOut()).toBe(true);
    });

    it('chưa đăng nhập vẫn gọi được, không ném', async () => {
      expect(service.isAuthenticated()).toBe(false);
      await expect(service.logout()).resolves.toBeUndefined();
    });

    it('thu hồi token rồi đăng xuất khỏi Keycloak (logoffAndRevokeTokens), xóa returnUrl', async () => {
      sessionStorage.setItem(RETURN_URL_KEY, '/sales');
      await service.logout();
      expect(oidc.logoffAndRevokeTokens).toHaveBeenCalledTimes(1);
      expect(oidc.logoff).not.toHaveBeenCalled();
      // luôn xóa cục bộ thêm một lần (lặp lại được), kể cả khi thư viện đã tự xóa
      expect(oidc.logoffLocal).toHaveBeenCalledTimes(1);
      expect(sessionStorage.getItem(RETURN_URL_KEY)).toBeNull();
    });

    it('thu hồi lỗi (thư viện ném trước khi đăng xuất): vẫn đăng xuất khỏi Keycloak bằng logoff', async () => {
      vi.spyOn(console, 'error').mockImplementation(() => undefined);
      oidc.logoffAndRevokeTokens.mockReturnValue(throwError(() => new Error('revoke token failed')));
      await service.logout();
      expect(oidc.logoff).toHaveBeenCalledTimes(1);
      expect(oidc.logoffLocal).toHaveBeenCalledTimes(1);
    });

    it('cả hai đều lỗi: xóa phiên cục bộ, không ném lỗi', async () => {
      vi.spyOn(console, 'error').mockImplementation(() => undefined);
      oidc.logoffAndRevokeTokens.mockReturnValue(throwError(() => new Error('a')));
      oidc.logoff.mockReturnValue(throwError(() => new Error('b')) as Observable<unknown>);
      await expect(service.logout()).resolves.toBeUndefined();
      expect(oidc.logoffLocal).toHaveBeenCalledTimes(1);
    });

    it('logoff chỉ trả of(null) (máy chủ báo trạng thái đổi): vẫn xóa token cục bộ', async () => {
      vi.spyOn(console, 'error').mockImplementation(() => undefined);
      oidc.logoffAndRevokeTokens.mockReturnValue(throwError(() => new Error('a')));
      oidc.logoff.mockReturnValue(of(null));
      await service.logout();
      expect(oidc.logoffLocal).toHaveBeenCalledTimes(1);
    });

    it('xóa cả mốc chống lặp và trạng thái lỗi đăng nhập', async () => {
      sessionStorage.setItem(AUTO_LOGIN_AT_KEY, new Date(nowMs).toISOString());
      sessionStorage.setItem(LOGIN_FAILED_AT_KEY, new Date(nowMs).toISOString());
      await service.logout();
      expect(sessionStorage.getItem(AUTO_LOGIN_AT_KEY)).toBeNull();
      expect(sessionStorage.getItem(LOGIN_FAILED_AT_KEY)).toBeNull();
      expect(service.loginError()).toBe(false);
    });
  });

  describe('init không chặn khởi động', () => {
    it('không đợi điều hướng về returnUrl (initializer không treo khi điều hướng chậm) và dùng replaceUrl', async () => {
      navigate.mockReturnValue(new Promise<boolean>(() => undefined));
      sessionStorage.setItem(RETURN_URL_KEY, '/sales/orders');
      oidc.checkAuth.mockReturnValue(of({ isAuthenticated: true }));
      await expect(service.init()).resolves.toBeUndefined();
      expect(navigate).toHaveBeenCalledExactlyOnceWith('/sales/orders', { replaceUrl: true });
    });

    it('điều hướng bị từ chối thì không làm init lỗi', async () => {
      navigate.mockRejectedValue(new Error('x'));
      sessionStorage.setItem(RETURN_URL_KEY, '/sales/orders');
      oidc.checkAuth.mockReturnValue(of({ isAuthenticated: true }));
      await expect(service.init()).resolves.toBeUndefined();
    });
  });

  describe('callback đăng nhập thất bại', () => {
    const FAILED = { isAuthenticated: false, errorMessage: 'could not find matching config for state abc' };

    it('callback thất bại: loginError, ghi mốc thất bại theo tab, không điều hướng', async () => {
      visit('/?code=abc&state=xyz&session_state=s&iss=http%3A%2F%2Fkc');
      sessionStorage.setItem(RETURN_URL_KEY, '/sales');
      oidc.checkAuth.mockReturnValue(of(FAILED));
      await service.init();
      expect(service.loginError()).toBe(true);
      expect(sessionStorage.getItem(LOGIN_FAILED_AT_KEY)).toBe(new Date(nowMs).toISOString());
      expect(sessionStorage.getItem(RETURN_URL_KEY)).toBeNull();
      expect(navigate).not.toHaveBeenCalled();
    });

    it('callback lỗi từ Keycloak (?error=…&state=…) cũng là callback thất bại', async () => {
      visit('/?error=access_denied&state=xyz');
      await service.init();
      expect(service.loginError()).toBe(true);
    });

    it('checkAuth ném lỗi trên callback: loginError', async () => {
      vi.spyOn(console, 'error').mockImplementation(() => undefined);
      visit('/?code=abc&state=xyz');
      oidc.checkAuth.mockReturnValue(throwError(() => new Error('lệch đồng hồ')));
      await service.init();
      expect(service.loginError()).toBe(true);
    });

    it('guard không còn tự chuyển sang Keycloak sau callback thất bại (không có vòng lặp)', async () => {
      visit('/?code=abc&state=xyz');
      oidc.checkAuth.mockReturnValue(of(FAILED));
      await service.init();

      expect(service.login('/sales')).toBe(false);
      expect(service.login('/sales')).toBe(false);
      expect(oidc.authorize).not.toHaveBeenCalled();
    });

    it('vòng đầy đủ: login → Keycloak → callback hỏng → nạp lại trang: không có lần authorize thứ hai', async () => {
      expect(service.login('/sales')).toBe(true);
      expect(oidc.authorize).toHaveBeenCalledTimes(1);

      // Keycloak đưa người dùng về với callback mà lõi không chấp nhận được.
      nowMs += 3_000;
      visit('/?code=abc&state=xyz');
      loadPage();
      oidc.checkAuth.mockReturnValue(of(FAILED));
      await service.init();
      expect(service.loginError()).toBe(true);
      expect(service.login('/sales')).toBe(false);

      // Người dùng nạp lại trang gốc ngay sau đó.
      nowMs += 2_000;
      visit('/');
      loadPage();
      await service.init();
      expect(service.loginError()).toBe(true);
      expect(service.login('/sales')).toBe(false);
      expect(oidc.authorize).not.toHaveBeenCalled();
    });

    it('sau hơn 30 giây nạp lại (không phải callback) thì cho thử tự động lại', async () => {
      visit('/?code=abc&state=xyz');
      oidc.checkAuth.mockReturnValue(of(FAILED));
      await service.init();

      nowMs += AUTO_LOGIN_WINDOW_MS + 1;
      visit('/');
      loadPage();
      await service.init();
      expect(service.loginError()).toBe(false);
      expect(service.login('/sales')).toBe(true);
      expect(oidc.authorize).toHaveBeenCalledTimes(1);
    });

    it('retryLogin (người dùng bấm) bỏ trạng thái lỗi và chuyển sang Keycloak', async () => {
      visit('/?code=abc&state=xyz');
      oidc.checkAuth.mockReturnValue(of(FAILED));
      await service.init();

      service.retryLogin('/sales');
      expect(service.loginError()).toBe(false);
      expect(oidc.authorize).toHaveBeenCalledTimes(1);
      expect(sessionStorage.getItem(RETURN_URL_KEY)).toBe('/sales');
      expect(sessionStorage.getItem(LOGIN_FAILED_AT_KEY)).toBeNull();
    });

    it('chưa đăng nhập, không phải callback, chưa từng thất bại: không có loginError', async () => {
      await service.init();
      expect(service.loginError()).toBe(false);
    });
  });

  describe('chống vòng lặp đăng nhập tự động', () => {
    it('login lần hai ở trang mới trong 30 giây (vừa tự động chuyển đi mà chưa đăng nhập được) bị từ chối', () => {
      expect(service.login('/sales')).toBe(true);
      expect(sessionStorage.getItem(AUTO_LOGIN_AT_KEY)).toBe(new Date(nowMs).toISOString());

      nowMs += 5_000;
      loadPage();
      expect(service.login('/sales')).toBe(false);
      expect(service.loginError()).toBe(true);
      expect(oidc.authorize).not.toHaveBeenCalled();
    });

    it('sau 30 giây thì cho login tự động lại', () => {
      service.login('/sales');
      nowMs += AUTO_LOGIN_WINDOW_MS;
      loadPage();
      expect(service.login('/sales')).toBe(true);
      expect(oidc.authorize).toHaveBeenCalledTimes(1);
    });

    it('đồng hồ lùi (mốc ở tương lai) vẫn coi là trong cửa sổ', () => {
      service.login('/sales');
      nowMs -= 10_000;
      loadPage();
      expect(service.login('/sales')).toBe(false);
    });

    it('nhiều guard gọi login cùng một lượt (cùng trang) chỉ chuyển đi một lần và không bị coi là vòng lặp', () => {
      expect(service.login('/sales/orders')).toBe(true);
      expect(service.login('/sales/orders')).toBe(true);
      expect(oidc.authorize).toHaveBeenCalledTimes(1);
      expect(service.loginError()).toBe(false);
    });

    it('callback thành công KHÔNG xóa mốc: lõi trả 401 bền vững rồi login tự động lần hai ngay sau đó bị từ chối', async () => {
      expect(service.login('/sales')).toBe(true);
      expect(oidc.authorize).toHaveBeenCalledTimes(1);

      // Keycloak đưa về callback hợp lệ; trang mới đăng nhập được.
      nowMs += 4_000;
      loadPage();
      oidc.checkAuth.mockReturnValue(of({ isAuthenticated: true }));
      await service.init();
      expect(sessionStorage.getItem(AUTO_LOGIN_AT_KEY)).toBe(new Date(nowMs - 4_000).toISOString());
      expect(service.loginError()).toBe(false);

      // Lõi trả 401 (thiếu audience, user-clients, tenant_id…), nơi gọi login() tự động lần hai.
      nowMs += 1_000;
      loadPage();
      expect(service.login('/sales')).toBe(false);
      expect(service.loginError()).toBe(true);
      expect(oidc.authorize).not.toHaveBeenCalled();
    });

    it('sau 30 giây kể từ lần tự động trước (đã đăng nhập xong) thì cho login tự động lại', async () => {
      service.login('/sales');
      nowMs += 4_000;
      loadPage();
      oidc.checkAuth.mockReturnValue(of({ isAuthenticated: true }));
      await service.init();

      nowMs += AUTO_LOGIN_WINDOW_MS;
      loadPage();
      expect(service.login('/sales')).toBe(true);
      expect(oidc.authorize).toHaveBeenCalledTimes(1);
    });

    it('đăng nhập lần đầu (chưa có mốc) đi qua', () => {
      expect(sessionStorage.getItem(AUTO_LOGIN_AT_KEY)).toBeNull();
      expect(service.login('/sales')).toBe(true);
      expect(oidc.authorize).toHaveBeenCalledTimes(1);
    });

    it('đăng xuất rồi đăng nhập lại ngay vẫn đi qua (logout xóa mốc)', async () => {
      service.login('/sales');
      nowMs += 4_000;
      loadPage();
      oidc.checkAuth.mockReturnValue(of({ isAuthenticated: true }));
      await service.init();
      await service.logout();

      nowMs += 1_000;
      loadPage();
      expect(service.login('/sales')).toBe(true);
      expect(oidc.authorize).toHaveBeenCalledTimes(1);
    });

    it('retryLogin vượt được cửa sổ (người dùng chủ động) và ghi lại mốc mới', () => {
      service.login('/sales');
      nowMs += 2_000;
      loadPage();
      expect(service.login('/sales')).toBe(false);

      service.retryLogin('/sales');
      expect(oidc.authorize).toHaveBeenCalledTimes(1);
      expect(sessionStorage.getItem(AUTO_LOGIN_AT_KEY)).toBe(new Date(nowMs).toISOString());
      expect(service.loginError()).toBe(false);
    });

    it('mốc ở tương lai xa (đồng hồ máy chỉnh lùi quá 30 giây) là mốc cũ: bị bỏ, login đi qua', () => {
      service.login('/sales');
      nowMs -= AUTO_LOGIN_WINDOW_MS + 1;
      loadPage();
      expect(service.login('/sales')).toBe(true);
      expect(oidc.authorize).toHaveBeenCalledTimes(1);
    });

    it('cờ thất bại ở tương lai xa cũng là mốc cũ khi nạp lại trang', async () => {
      visit('/?code=abc&state=xyz');
      oidc.checkAuth.mockReturnValue(of({ isAuthenticated: false, errorMessage: 'x' }));
      await service.init();

      nowMs -= AUTO_LOGIN_WINDOW_MS + 1;
      visit('/');
      loadPage();
      await service.init();
      expect(service.loginError()).toBe(false);
      expect(sessionStorage.getItem(LOGIN_FAILED_AT_KEY)).toBeNull();
    });

    it('authorize không đưa trang đi (lỗi âm thầm): sau 10 giây login không còn giả vờ thành công, rơi vào loginError', () => {
      expect(service.login('/sales')).toBe(true);
      nowMs += REDIRECT_WAIT_MS - 1;
      expect(service.login('/sales')).toBe(true);
      expect(oidc.authorize).toHaveBeenCalledTimes(1);

      nowMs += 1;
      expect(service.login('/sales')).toBe(false);
      expect(service.loginError()).toBe(true);
      expect(oidc.authorize).toHaveBeenCalledTimes(1);
    });

    it('authorize lỗi âm thầm rồi người dùng bấm thử lại: retryLogin gọi authorize lần nữa', () => {
      service.login('/sales');
      nowMs += REDIRECT_WAIT_MS + 1;
      expect(service.login('/sales')).toBe(false);

      service.retryLogin('/sales');
      expect(oidc.authorize).toHaveBeenCalledTimes(2);
      expect(service.loginError()).toBe(false);
    });

    it('sessionStorage không ghi được: login vẫn chạy (chỉ mất mốc chống lặp qua trang)', () => {
      vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
        throw new DOMException('đầy', 'QuotaExceededError');
      });
      expect(service.login('/sales')).toBe(true);
      expect(oidc.authorize).toHaveBeenCalledTimes(1);
    });
  });

  describe('returnUrl không mang tham số callback', () => {
    it('login bỏ code, state, session_state, iss, error, error_description khỏi returnUrl trước khi lưu', () => {
      service.login('/sales?code=abc&state=xyz&session_state=s&iss=i&error=e&error_description=d&page=2#top');
      expect(sessionStorage.getItem(RETURN_URL_KEY)).toBe('/sales?page=2#top');
    });

    it('URL callback hỏng làm returnUrl: chỉ còn đường dẫn', () => {
      service.login('/?code=abc&state=xyz');
      expect(sessionStorage.getItem(RETURN_URL_KEY)).toBeNull();
    });

    it('returnUrl cũ chứa tham số callback đã nằm sẵn trong sessionStorage cũng được làm sạch khi dùng', async () => {
      sessionStorage.setItem(RETURN_URL_KEY, '/sales?state=xyz&page=2');
      oidc.checkAuth.mockReturnValue(of({ isAuthenticated: true }));
      await service.init();
      expect(navigate).toHaveBeenCalledExactlyOnceWith('/sales?page=2', { replaceUrl: true });
    });
  });
});

describe('cleanReturnUrl', () => {
  it.each([
    ['/sales?code=1&state=2', '/sales'],
    ['/sales?a=1&code=1&b=2', '/sales?a=1&b=2'],
    ['/sales?session_state=s&iss=i', '/sales'],
    ['/sales?error=x&error_description=y#f', '/sales#f'],
    ['/sales?page=2', '/sales?page=2'],
    ['/', '/'],
  ])('%s thành %s', (input, expected) => {
    expect(cleanReturnUrl(input)).toBe(expected);
  });

  it.each(['https://evil.test/?state=1', '//evil.test', 'javascript:alert(1)', 42])('vẫn từ chối %j', (value) => {
    expect(cleanReturnUrl(value)).toBe('/');
  });
});

describe('isAuthCallbackUrl', () => {
  it.each([
    ['http://localhost:4200/?code=a&state=b', true],
    ['http://localhost:4200/?error=access_denied&state=b', true],
    ['http://localhost:4200/?code=a', false],
    ['http://localhost:4200/?state=b', false],
    ['http://localhost:4200/sales?page=2', false],
    ['không phải url', false],
  ])('%s là %s', (href, expected) => {
    expect(isAuthCallbackUrl(href)).toBe(expected);
  });
});
