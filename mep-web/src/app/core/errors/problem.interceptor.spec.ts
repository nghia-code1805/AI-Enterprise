import { signal } from '@angular/core';
import {
  HttpClient,
  HttpContext,
  HttpErrorResponse,
  HttpHeaders,
  provideHttpClient,
  withInterceptors,
} from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting, TestRequest } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { API_BASE_URL } from '@api/api-base-url';
import { OidcSecurityService } from 'angular-auth-oidc-client';
import { Observable, of } from 'rxjs';
import { AuthService, NOW_MS, REDIRECT_WAIT_MS } from '../auth/auth.service';
import { SILENT_ERRORS } from '../http/http-context';
import { IdempotencyKeyError } from '../http/idempotency';
import { ApiError, ErrorCodes } from './api-error';
import { problemInterceptor } from './problem.interceptor';

const BASE = 'http://localhost:8180';
const URL = `${BASE}/api/me`;
const PROBLEM_HEADERS = new HttpHeaders({ 'Content-Type': 'application/problem+json;charset=UTF-8' });

function problem(status: number, code: string): object {
  return {
    type: `urn:mep:problem:${code}`,
    title: 'Tiêu đề',
    status,
    detail: 'Chi tiết.',
    instance: '/api/me',
    code,
    traceId: 'a'.repeat(32),
    errors: [],
  };
}

describe('problemInterceptor', () => {
  let http: HttpClient;
  let controller: HttpTestingController;
  let auth: AuthService;
  let login: ReturnType<typeof vi.spyOn>;
  let refresh: ReturnType<typeof vi.fn>;
  let authorize: ReturnType<typeof vi.fn>;
  let nowMs: number;

  beforeEach(() => {
    sessionStorage.clear();
    nowMs = 1_800_000_000_000;
    refresh = vi.fn(() => of({ isAuthenticated: false }));
    authorize = vi.fn();
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        provideHttpClient(withInterceptors([problemInterceptor])),
        provideHttpClientTesting(),
        { provide: API_BASE_URL, useValue: BASE },
        { provide: NOW_MS, useValue: () => nowMs },
        {
          provide: OidcSecurityService,
          useValue: {
            authenticated: signal({ isAuthenticated: true }),
            forceRefreshSession: refresh,
            authorize,
            getAccessToken: () => of('tok'),
          },
        },
      ],
    });
    http = TestBed.inject(HttpClient);
    controller = TestBed.inject(HttpTestingController);
    auth = TestBed.inject(AuthService);
    login = vi.spyOn(auth, 'login');
    vi.spyOn(TestBed.inject(Router), 'url', 'get').mockReturnValue('/sales/orders?page=2');
  });

  afterEach(() => {
    controller.verify();
    sessionStorage.clear();
    vi.restoreAllMocks();
  });

  /** Chờ tới khi có đúng một request tới `url` (các bước làm mới token chạy qua Promise). */
  async function nextRequest(url: string): Promise<TestRequest> {
    for (let i = 0; i < 50; i += 1) {
      const found = controller.match(url);
      if (found.length > 0) {
        return found[0] as TestRequest;
      }
      await new Promise((resolve) => setTimeout(resolve));
    }
    throw new Error(`Không có request tới ${url}`);
  }

  async function settle(): Promise<void> {
    for (let i = 0; i < 10; i += 1) {
      await new Promise((resolve) => setTimeout(resolve));
    }
  }

  function capture<T>(source: Observable<T>): { value?: T; error?: unknown } {
    const out: { value?: T; error?: unknown } = {};
    source.subscribe({ next: (v) => (out.value = v), error: (e: unknown) => (out.error = e) });
    return out;
  }

  describe('401 step-up (MEP-PLT-MFA-REQUIRED)', () => {
    it('không làm mới token, không đăng nhập tự động; báo ApiError mang acr_values và max_age', async () => {
      const out = capture(http.get(URL));
      controller
        .expectOne(URL)
        .flush(
          { ...problem(401, 'MEP-PLT-MFA-REQUIRED'), acr_values: 'mep-mfa', max_age: 900 },
          { status: 401, statusText: 'Unauthorized', headers: PROBLEM_HEADERS },
        );
      await settle();
      controller.expectNone(URL);
      expect(refresh).not.toHaveBeenCalled();
      expect(login).not.toHaveBeenCalled();
      expect(authorize).not.toHaveBeenCalled();
      const error = out.error as ApiError;
      expect(error.status).toBe(401);
      expect(error.code).toBe('MEP-PLT-MFA-REQUIRED');
      expect(error.acrValues).toBe('mep-mfa');
      expect(error.maxAge).toBe(900);
    });
  });

  describe('đổi lỗi của lõi thành ApiError', () => {
    it('problem+json thành ApiError đủ trường', () => {
      const out = capture(http.get(URL));
      controller
        .expectOne(URL)
        .flush(problem(409, 'MEP-API-CONFLICT'), { status: 409, statusText: 'Conflict', headers: PROBLEM_HEADERS });
      const error = out.error as ApiError;
      expect(error).toBeInstanceOf(ApiError);
      expect(error.status).toBe(409);
      expect(error.code).toBe('MEP-API-CONFLICT');
      expect(error.title).toBe('Tiêu đề');
      expect(error.detail).toBe('Chi tiết.');
      expect(error.traceId).toBe('a'.repeat(32));
      expect(error.errors).toEqual([]);
      expect(error.silent).toBe(false);
    });

    it('HTML 502 của proxy thành MEP-WEB-UNEXPECTED, status 502', async () => {
      const out = capture(http.get(URL, { context: new HttpContext() }));
      controller.expectOne(URL).flush('<html>Bad Gateway</html>', { status: 502, statusText: 'Bad Gateway' });
      const error = out.error as ApiError;
      expect(error.code).toBe(ErrorCodes.UNEXPECTED);
      expect(error.status).toBe(502);
      expect(error.message).not.toContain('<');
    });

    it('status 0 thành MEP-WEB-NETWORK', () => {
      const out = capture(http.get(URL));
      controller.expectOne(URL).error(new ProgressEvent('error'));
      expect((out.error as ApiError).code).toBe(ErrorCodes.NETWORK);
      expect((out.error as ApiError).status).toBe(0);
    });

    it('SILENT_ERRORS trong context đánh dấu silent', () => {
      const out = capture(http.get(URL, { context: new HttpContext().set(SILENT_ERRORS, true) }));
      controller.expectOne(URL).flush(problem(500, 'MEP-API-INTERNAL'), { status: 500, statusText: 'x' });
      expect((out.error as ApiError).silent).toBe(true);
    });

    it('thành công đi qua không đổi', () => {
      const out = capture(http.get(URL));
      controller.expectOne(URL).flush({ ok: 1 });
      expect(out.value).toEqual({ ok: 1 });
      expect(login).not.toHaveBeenCalled();
    });

    it('lỗi không phải HttpErrorResponse (lỗi lập trình trước khi gửi) đi qua nguyên vẹn', () => {
      const original = new IdempotencyKeyError('thiếu khóa');
      const failing = new Observable<never>((subscriber) => subscriber.error(original));
      // Dựng chuỗi riêng: interceptor đứng trên một handler ném lỗi sẵn.
      TestBed.resetTestingModule();
      TestBed.configureTestingModule({
        providers: [
          provideRouter([]),
          provideHttpClient(withInterceptors([problemInterceptor, () => failing])),
          provideHttpClientTesting(),
          { provide: API_BASE_URL, useValue: BASE },
          { provide: OidcSecurityService, useValue: { authenticated: signal({ isAuthenticated: true }) } },
        ],
      });
      const out = capture(TestBed.inject(HttpClient).get(URL));
      expect(out.error).toBe(original);
    });
  });

  describe('request không phải lõi', () => {
    it('lỗi của Keycloak giữ nguyên HttpErrorResponse (thư viện OIDC đọc status/error của nó)', () => {
      const tokenUrl = 'http://localhost:8280/realms/mep/protocol/openid-connect/token';
      const out = capture(http.post(tokenUrl, 'grant_type=refresh_token'));
      controller.expectOne(tokenUrl).flush({ error: 'invalid_grant' }, { status: 400, statusText: 'Bad Request' });
      expect(out.error).toBeInstanceOf(HttpErrorResponse);
      expect((out.error as HttpErrorResponse).error).toEqual({ error: 'invalid_grant' });
    });

    it('401 từ nơi khác không làm mới token, không đăng nhập', async () => {
      const url = 'http://localhost:8280/realms/mep/userinfo';
      const out = capture(http.get(url));
      controller.expectOne(url).flush('x', { status: 401, statusText: 'Unauthorized' });
      await settle();
      expect(out.error).toBeInstanceOf(HttpErrorResponse);
      expect(refresh).not.toHaveBeenCalled();
      expect(login).not.toHaveBeenCalled();
    });

    it('401 từ host giả mạo lõi cũng không kích hoạt gì', async () => {
      const url = 'http://localhost:8180.evil.test/api/me';
      capture(http.get(url));
      controller.expectOne(url).flush('x', { status: 401, statusText: 'Unauthorized' });
      await settle();
      expect(refresh).not.toHaveBeenCalled();
      expect(login).not.toHaveBeenCalled();
    });
  });

  describe('401 từ lõi', () => {
    it('làm mới thành công: gửi lại đúng một lần request gốc và trả kết quả của lần đó', async () => {
      refresh.mockReturnValue(of({ isAuthenticated: true }));
      const out = capture(http.get(URL));
      controller.expectOne(URL).flush(problem(401, 'MEP-API-UNAUTHENTICATED'), { status: 401, statusText: 'x' });
      const retried = await nextRequest(URL);
      retried.flush({ ok: 2 });
      expect(out.value).toEqual({ ok: 2 });
      expect(refresh).toHaveBeenCalledTimes(1);
      expect(login).not.toHaveBeenCalled();
    });

    it('làm mới thất bại: gọi login(URL hiện tại) một lần, lỗi ApiError 401, không gửi lại', async () => {
      const out = capture(http.get(URL));
      controller.expectOne(URL).flush(problem(401, 'MEP-API-UNAUTHENTICATED'), { status: 401, statusText: 'x' });
      await settle();
      expect(login).toHaveBeenCalledExactlyOnceWith('/sales/orders?page=2');
      expect(authorize).toHaveBeenCalledTimes(1);
      expect((out.error as ApiError).status).toBe(401);
      expect((out.error as ApiError).code).toBe('MEP-API-UNAUTHENTICATED');
      controller.expectNone(URL);
    });

    it('làm mới được nhưng lần gửi lại vẫn 401: login một lần, không vòng lặp (hai request tổng cộng)', async () => {
      refresh.mockReturnValue(of({ isAuthenticated: true }));
      const out = capture(http.get(URL));
      controller.expectOne(URL).flush(problem(401, 'MEP-API-UNAUTHENTICATED'), { status: 401, statusText: 'x' });
      const retried = await nextRequest(URL);
      retried.flush(problem(401, 'MEP-API-UNAUTHENTICATED'), { status: 401, statusText: 'x' });
      await settle();
      controller.expectNone(URL);
      expect(refresh).toHaveBeenCalledTimes(1);
      expect(login).toHaveBeenCalledTimes(1);
      expect((out.error as ApiError).status).toBe(401);
    });

    it('làm mới được, lần gửi lại lỗi khác (403): ApiError 403, không đăng nhập', async () => {
      refresh.mockReturnValue(of({ isAuthenticated: true }));
      const out = capture(http.get(URL));
      controller.expectOne(URL).flush(problem(401, 'MEP-API-UNAUTHENTICATED'), { status: 401, statusText: 'x' });
      (await nextRequest(URL)).flush(problem(403, 'MEP-API-FORBIDDEN'), { status: 403, statusText: 'x' });
      await settle();
      expect((out.error as ApiError).code).toBe('MEP-API-FORBIDDEN');
      expect(login).not.toHaveBeenCalled();
    });

    it('hai 401 đồng thời: làm mới đúng một lần, login đúng một lần', async () => {
      const a = capture(http.get(URL));
      const b = capture(http.get(`${BASE}/api/updates`));
      controller.expectOne(URL).flush(problem(401, 'MEP-API-UNAUTHENTICATED'), { status: 401, statusText: 'x' });
      controller.expectOne(`${BASE}/api/updates`).flush(problem(401, 'MEP-API-UNAUTHENTICATED'), {
        status: 401,
        statusText: 'x',
      });
      await settle();
      expect(refresh).toHaveBeenCalledTimes(1);
      expect(login).toHaveBeenCalledTimes(1);
      expect(authorize).toHaveBeenCalledTimes(1);
      expect((a.error as ApiError).status).toBe(401);
      expect((b.error as ApiError).status).toBe(401);
    });

    it('hai 401 đồng thời, làm mới thành công: mỗi request được gửi lại đúng một lần, không login', async () => {
      refresh.mockReturnValue(of({ isAuthenticated: true }));
      const a = capture(http.get(URL));
      const b = capture(http.get(`${BASE}/api/updates`));
      controller.expectOne(URL).flush(problem(401, 'MEP-API-UNAUTHENTICATED'), { status: 401, statusText: 'x' });
      controller.expectOne(`${BASE}/api/updates`).flush(problem(401, 'MEP-API-UNAUTHENTICATED'), {
        status: 401,
        statusText: 'x',
      });
      (await nextRequest(URL)).flush({ a: 1 });
      (await nextRequest(`${BASE}/api/updates`)).flush({ b: 1 });
      expect(a.value).toEqual({ a: 1 });
      expect(b.value).toEqual({ b: 1 });
      expect(refresh).toHaveBeenCalledTimes(1);
      expect(login).not.toHaveBeenCalled();
    });

    it('lỗi khi làm mới (mạng) coi như thất bại: login một lần', async () => {
      refresh.mockReturnValue(new Observable((subscriber) => subscriber.error(new Error('mất mạng'))));
      capture(http.get(URL));
      controller.expectOne(URL).flush('x', { status: 401, statusText: 'x' });
      await settle();
      expect(login).toHaveBeenCalledTimes(1);
    });

    it('guard vừa gọi login (đang chuyển sang Keycloak): 401 của /api/me không chuyển lần nữa, không lặp vòng', async () => {
      auth.login('/sales');
      expect(authorize).toHaveBeenCalledTimes(1);
      capture(http.get(URL));
      controller.expectOne(URL).flush('x', { status: 401, statusText: 'x' });
      await settle();
      expect(authorize).toHaveBeenCalledTimes(1);
    });

    it('sau REDIRECT_WAIT_MS mà trang vẫn còn: login được thử lại, cửa sổ chống lặp của AuthService vẫn chặn', async () => {
      capture(http.get(URL));
      controller.expectOne(URL).flush('x', { status: 401, statusText: 'x' });
      await settle();
      expect(login).toHaveBeenCalledTimes(1);

      nowMs += REDIRECT_WAIT_MS + 1;
      capture(http.get(URL));
      controller.expectOne(URL).flush('x', { status: 401, statusText: 'x' });
      await settle();
      expect(login).toHaveBeenCalledTimes(2);
      // AuthService thấy mốc tự động trước còn trong cửa sổ 30 giây nên không gọi authorize lần hai.
      expect(authorize).toHaveBeenCalledTimes(1);
      expect(auth.loginError()).toBe(true);
    });

    it('đang điều hướng: login nhận URL đích của lần điều hướng, không phải URL cũ', async () => {
      const router = TestBed.inject(Router);
      const target = router.parseUrl('/purchasing/orders?page=3');
      (router as unknown as { currentNavigation: () => unknown }).currentNavigation = () => ({ extractedUrl: target });
      capture(http.get(URL));
      controller.expectOne(URL).flush('x', { status: 401, statusText: 'x' });
      await settle();
      expect(login).toHaveBeenCalledExactlyOnceWith('/purchasing/orders?page=3');
    });

    it('không có điều hướng đang chạy: dùng URL hiện tại của router', async () => {
      const router = TestBed.inject(Router);
      (router as unknown as { currentNavigation: () => unknown }).currentNavigation = () => null;
      capture(http.get(URL));
      controller.expectOne(URL).flush('x', { status: 401, statusText: 'x' });
      await settle();
      expect(login).toHaveBeenCalledExactlyOnceWith('/sales/orders?page=2');
    });

    it('403 và các lỗi khác không làm mới token, không đăng nhập', async () => {
      for (const [status, code] of [
        [403, 'MEP-API-FORBIDDEN'],
        [404, 'MEP-API-NOT-FOUND'],
        [500, 'MEP-API-INTERNAL'],
      ] as const) {
        capture(http.get(URL));
        controller.expectOne(URL).flush(problem(status, code), { status, statusText: 'x' });
      }
      await settle();
      expect(refresh).not.toHaveBeenCalled();
      expect(login).not.toHaveBeenCalled();
    });

    it('POST 401: làm mới rồi gửi lại cùng request (thân và header giữ nguyên)', async () => {
      refresh.mockReturnValue(of({ isAuthenticated: true }));
      const url = `${BASE}/api/sales-orders`;
      const out = capture(http.post(url, { a: 1 }, { headers: { 'X-Test': '1' } }));
      controller.expectOne(url).flush('x', { status: 401, statusText: 'x' });
      const retried = await nextRequest(url);
      expect(retried.request.method).toBe('POST');
      expect(retried.request.body).toEqual({ a: 1 });
      expect(retried.request.headers.get('X-Test')).toBe('1');
      retried.flush({ id: 'x' });
      expect(out.value).toEqual({ id: 'x' });
    });
  });
});
