import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting, TestRequest } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { API_BASE_URL } from '@api/api-base-url';
import { of } from 'rxjs';
import { AuthService } from '../auth/auth.service';
import { authTokenInterceptor } from '../auth/auth-token.interceptor';
import { ApiError } from '../errors/api-error';
import { problemInterceptor } from '../errors/problem.interceptor';
import { IdempotencyKeyError, withIdempotencyKey } from './idempotency';
import { idempotencyInterceptor } from './idempotency.interceptor';
import { MEP_HTTP_INTERCEPTORS, provideMepHttp } from './provide-http';
import { RETRY_JITTER_MS, retryInterceptor } from './retry.interceptor';

const BASE = 'http://localhost:8180';
const KEY = '0193a000-0000-7000-8000-00000000000a';
const TRACE = 'b'.repeat(32);

function problemBody(status: number, code: string): object {
  return {
    type: `urn:mep:problem:${code}`,
    title: 't',
    status,
    detail: 'd',
    instance: '/',
    code,
    traceId: TRACE,
    errors: [],
  };
}

describe('provideMepHttp (chuỗi interceptor thật)', () => {
  let http: HttpClient;
  let controller: HttpTestingController;
  let tokens: string[];
  let accessToken: ReturnType<typeof vi.fn>;
  let refreshSession: ReturnType<typeof vi.fn>;
  let login: ReturnType<typeof vi.fn>;

  beforeEach(() => {
    vi.useFakeTimers();
    tokens = ['tok-1'];
    accessToken = vi.fn(() => of(tokens[tokens.length - 1] as string));
    refreshSession = vi.fn(() => {
      tokens.push(`tok-${tokens.length + 1}`);
      return Promise.resolve(true);
    });
    login = vi.fn(() => true);
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        provideMepHttp(),
        provideHttpClientTesting(),
        { provide: API_BASE_URL, useValue: BASE },
        { provide: AuthService, useValue: { accessToken, refreshSession, login } },
        { provide: RETRY_JITTER_MS, useValue: () => 0 },
      ],
    });
    vi.spyOn(TestBed.inject(Router), 'url', 'get').mockReturnValue('/');
    http = TestBed.inject(HttpClient);
    controller = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    controller.verify();
    vi.useRealTimers();
    vi.restoreAllMocks();
  });

  function fail(req: TestRequest, status: number, code: string): void {
    req.flush(problemBody(status, code), { status, statusText: 'x' });
  }

  it('thứ tự từ ngoài vào trong: problem, retry, idempotency, auth (retry trước auth để thử lại lấy token mới)', () => {
    expect(MEP_HTTP_INTERCEPTORS).toEqual([
      problemInterceptor,
      retryInterceptor,
      idempotencyInterceptor,
      authTokenInterceptor,
    ]);
  });

  it('GET thử lại mang token hiện tại của lần thử đó, không phải token đã chụp ở lần đầu', async () => {
    http.get(`${BASE}/api/me`).subscribe({ error: () => undefined });
    const first = controller.expectOne(`${BASE}/api/me`);
    expect(first.request.headers.get('Authorization')).toBe('Bearer tok-1');
    fail(first, 503, 'MEP-API-BUSY');

    tokens.push('tok-moi'); // token được làm mới (ví dụ bởi vòng làm mới định kỳ) trong lúc chờ thử lại
    await vi.advanceTimersByTimeAsync(500);
    const second = controller.expectOne(`${BASE}/api/me`);
    expect(second.request.headers.get('Authorization')).toBe('Bearer tok-moi');
    second.flush({});
    expect(accessToken).toHaveBeenCalledTimes(2);
  });

  it('GET 503 liên tiếp: bốn request rồi ApiError MEP-API-BUSY (đã đổi từ HttpErrorResponse)', async () => {
    let failure: unknown;
    http.get(`${BASE}/api/me`).subscribe({ error: (error: unknown) => (failure = error) });
    for (const wait of [0, 500, 1000, 2000]) {
      await vi.advanceTimersByTimeAsync(wait);
      fail(controller.expectOne(`${BASE}/api/me`), 503, 'MEP-API-BUSY');
    }
    await vi.advanceTimersByTimeAsync(60_000);
    expect(failure).toBeInstanceOf(ApiError);
    expect((failure as ApiError).code).toBe('MEP-API-BUSY');
    expect((failure as ApiError).traceId).toBe(TRACE);
  });

  it('POST có khóa: mang cả Idempotency-Key lẫn Authorization; 503 không tự thử lại', async () => {
    http
      .post(`${BASE}/api/sales-orders`, { a: 1 }, { context: withIdempotencyKey(KEY) })
      .subscribe({ error: () => undefined });
    const req = controller.expectOne(`${BASE}/api/sales-orders`);
    expect(req.request.headers.get('Idempotency-Key')).toBe(KEY);
    expect(req.request.headers.get('Authorization')).toBe('Bearer tok-1');
    fail(req, 503, 'MEP-API-BUSY');
    await vi.advanceTimersByTimeAsync(60_000);
    controller.expectNone(`${BASE}/api/sales-orders`);
  });

  it('POST không khóa: IdempotencyKeyError nguyên vẹn (không thành ApiError), không hỏi token, không gửi', () => {
    let failure: unknown;
    http.post(`${BASE}/api/sales-orders`, {}).subscribe({ error: (error: unknown) => (failure = error) });
    controller.expectNone(`${BASE}/api/sales-orders`);
    expect(failure).toBeInstanceOf(IdempotencyKeyError);
    expect(accessToken).not.toHaveBeenCalled();
  });

  it('401: làm mới token rồi gửi lại với token mới; POST giữ nguyên khóa', async () => {
    let result: unknown;
    http
      .post(`${BASE}/api/sales-orders`, { a: 1 }, { context: withIdempotencyKey(KEY) })
      .subscribe((value) => (result = value));
    const first = controller.expectOne(`${BASE}/api/sales-orders`);
    expect(first.request.headers.get('Authorization')).toBe('Bearer tok-1');
    fail(first, 401, 'MEP-API-UNAUTHENTICATED');
    await vi.advanceTimersByTimeAsync(0);
    const second = controller.expectOne(`${BASE}/api/sales-orders`);
    expect(second.request.headers.get('Authorization')).toBe('Bearer tok-2');
    expect(second.request.headers.get('Idempotency-Key')).toBe(KEY);
    second.flush({ id: 'x' });
    expect(result).toEqual({ id: 'x' });
    expect(refreshSession).toHaveBeenCalledTimes(1);
    expect(login).not.toHaveBeenCalled();
  });

  it('401 không làm mới được: login một lần, không thử lại GET (401 không nằm trong trạng thái thử lại)', async () => {
    refreshSession.mockResolvedValue(false);
    let failure: unknown;
    http.get(`${BASE}/api/me`).subscribe({ error: (error: unknown) => (failure = error) });
    fail(controller.expectOne(`${BASE}/api/me`), 401, 'MEP-API-UNAUTHENTICATED');
    await vi.advanceTimersByTimeAsync(60_000);
    controller.expectNone(`${BASE}/api/me`);
    expect(login).toHaveBeenCalledTimes(1);
    expect((failure as ApiError).status).toBe(401);
  });

  it('Keycloak: POST token endpoint không có khóa, không có token, lỗi giữ nguyên HttpErrorResponse', async () => {
    const url = 'http://localhost:8280/realms/mep/protocol/openid-connect/token';
    let failure: unknown;
    http.post(url, 'grant_type=refresh_token').subscribe({ error: (error: unknown) => (failure = error) });
    const req = controller.expectOne(url);
    expect(req.request.headers.has('Authorization')).toBe(false);
    expect(req.request.headers.has('Idempotency-Key')).toBe(false);
    req.flush({ error: 'invalid_grant' }, { status: 400, statusText: 'Bad Request' });
    await vi.advanceTimersByTimeAsync(60_000);
    expect(failure).toBeInstanceOf(HttpErrorResponse);
    expect(accessToken).not.toHaveBeenCalled();
  });

  it('Keycloak: GET well-known 503 không bị thử lại (thư viện OIDC tự lo)', async () => {
    const url = 'http://localhost:8280/realms/mep/.well-known/openid-configuration';
    http.get(url).subscribe({ error: () => undefined });
    controller.expectOne(url).flush('x', { status: 503, statusText: 'x' });
    await vi.advanceTimersByTimeAsync(60_000);
    controller.expectNone(url);
  });
});
