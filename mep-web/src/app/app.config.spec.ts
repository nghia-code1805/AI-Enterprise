import { HttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting, TestRequest } from '@angular/common/http/testing';
import { ApplicationInitStatus, DEFAULT_CURRENCY_CODE, LOCALE_ID, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { API_BASE_URL } from '@api/api-base-url';
import { of } from 'rxjs';
import { APP_MODULES } from './core/layout/app-module';
import { PERMISSIONS } from '@shared/permissions';
import { buildAppConfig, mepUiOptions } from './app.config';
import { MODULE_CATALOG } from './app.modules';
import { APP_CONFIG, AppConfig } from './core/config/app-config';
import { AuthService } from './core/auth/auth.service';
import { AppBootstrap } from './core/bootstrap/app-bootstrap';
import { ApiError } from './core/errors/api-error';
import { IdempotentCommand, withIdempotencyKey } from './core/http/idempotency';
import { RETRY_JITTER_MS } from './core/http/retry.interceptor';
import { SessionStore } from './core/session/session.store';

const CONFIG: AppConfig = {
  apiBaseUrl: 'http://localhost:8180',
  oidc: { authority: 'http://localhost:8280/realms/mep', clientId: 'mep-web', scope: 'openid profile email' },
};
const BASE = CONFIG.apiBaseUrl;
const TRACE = 'a'.repeat(32);

function problem(status: number, code: string): object {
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

describe('mepUiOptions (nối khóa giấy phép PrimeUI từ cấu hình)', () => {
  it('cấu hình có primeLicenseKey: chuyển nguyên chuỗi sang licenseKey', () => {
    expect(mepUiOptions({ ...CONFIG, primeLicenseKey: 'khoa-gia-chi-de-thu' })).toEqual({
      licenseKey: 'khoa-gia-chi-de-thu',
    });
  });

  it('không có primeLicenseKey: không đặt licenseKey (không phải chuỗi rỗng hay undefined)', () => {
    const options = mepUiOptions(CONFIG);
    expect(options).toEqual({});
    expect('licenseKey' in options).toBe(false);
  });
});

describe('buildAppConfig (providers thật của ứng dụng)', () => {
  let http: HttpClient;
  let controller: HttpTestingController;
  let accessToken: ReturnType<typeof vi.fn>;
  const init = vi.fn(() => Promise.resolve());

  beforeEach(() => {
    vi.useFakeTimers();
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
    accessToken = vi.fn(() => of('tok-1'));
    init.mockClear();
    TestBed.configureTestingModule({
      providers: [
        ...buildAppConfig(CONFIG).providers,
        provideHttpClientTesting(),
        { provide: AuthService, useValue: { accessToken, isAuthenticated: signal(false), login: vi.fn(() => true) } },
        { provide: AppBootstrap, useValue: { init } },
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

  const fail = (req: TestRequest, status: number, code: string) =>
    req.flush(problem(status, code), { status, statusText: 'x' });

  it('cấp cấu hình chạy, địa chỉ lõi, danh mục phân hệ và token quyền', () => {
    expect(TestBed.inject(APP_CONFIG)).toBe(CONFIG);
    expect(TestBed.inject(API_BASE_URL)).toBe(BASE);
    expect(TestBed.inject(APP_MODULES)).toBe(MODULE_CATALOG);
    expect(TestBed.inject(PERMISSIONS)).toBe(TestBed.inject(SessionStore).permissions);
  });

  it('locale của ứng dụng là vi và tiền tệ mặc định VND', () => {
    expect(TestBed.inject(LOCALE_ID)).toBe('vi');
    expect(TestBed.inject(DEFAULT_CURRENCY_CODE)).toBe('VND');
  });

  it('chạy AppBootstrap.init() như một app initializer', async () => {
    await TestBed.inject(ApplicationInitStatus).donePromise;
    expect(init).toHaveBeenCalledTimes(1);
  });

  it('GET 503, 503, 200: ba request, request nào cũng có Authorization', async () => {
    let result: unknown;
    http.get(`${BASE}/api/me`).subscribe((value) => (result = value));
    for (const wait of [0, 500, 1000]) {
      await vi.advanceTimersByTimeAsync(wait);
      const req = controller.expectOne(`${BASE}/api/me`);
      expect(req.request.headers.get('Authorization')).toBe('Bearer tok-1');
      if (wait < 1000) {
        fail(req, 503, 'MEP-API-BUSY');
      } else {
        req.flush({ ok: true });
      }
    }
    expect(result).toEqual({ ok: true });
  });

  it('POST có khóa: Idempotency-Key và Authorization có ở mọi lần gửi, gửi lại (retry) giữ đúng khóa; bấm mới là khóa mới', async () => {
    const command = new IdempotentCommand((key) =>
      http.post(`${BASE}/api/sales-orders`, { a: 1 }, { context: withIdempotencyKey(key) }),
    );
    command.execute().subscribe({ error: () => undefined });
    const first = controller.expectOne(`${BASE}/api/sales-orders`);
    const key = first.request.headers.get('Idempotency-Key');
    expect(key).toBeTruthy();
    expect(first.request.headers.get('Authorization')).toBe('Bearer tok-1');
    fail(first, 503, 'MEP-API-BUSY');
    await vi.advanceTimersByTimeAsync(0);

    command.retry().subscribe({ error: () => undefined });
    const second = controller.expectOne(`${BASE}/api/sales-orders`);
    expect(second.request.headers.get('Idempotency-Key')).toBe(key);
    expect(second.request.headers.get('Authorization')).toBe('Bearer tok-1');
    fail(second, 503, 'MEP-API-BUSY');
    await vi.advanceTimersByTimeAsync(0);

    command.execute().subscribe({ error: () => undefined });
    const third = controller.expectOne(`${BASE}/api/sales-orders`);
    expect(third.request.headers.get('Idempotency-Key')).not.toBe(key);
    third.flush({});
  });

  it('POST 409 MEP-API-CONFLICT ra ApiError (không còn HttpErrorResponse)', async () => {
    let failure: unknown;
    http
      .post(`${BASE}/api/sales-orders`, {}, { context: withIdempotencyKey('0193a000-0000-7000-8000-00000000000a') })
      .subscribe({ error: (error: unknown) => (failure = error) });
    fail(controller.expectOne(`${BASE}/api/sales-orders`), 409, 'MEP-API-CONFLICT');
    await vi.advanceTimersByTimeAsync(0);
    expect(failure).toBeInstanceOf(ApiError);
    expect((failure as ApiError).code).toBe('MEP-API-CONFLICT');
    expect((failure as ApiError).status).toBe(409);
  });

  it('request tới Keycloak không mang Authorization hay Idempotency-Key và lỗi giữ nguyên HttpErrorResponse', async () => {
    let failure: unknown;
    http
      .post('http://localhost:8280/realms/mep/protocol/openid-connect/token', 'x')
      .subscribe({ error: (error: unknown) => (failure = error) });
    const req = controller.expectOne('http://localhost:8280/realms/mep/protocol/openid-connect/token');
    expect(req.request.headers.has('Authorization')).toBe(false);
    expect(req.request.headers.has('Idempotency-Key')).toBe(false);
    req.flush('no', { status: 400, statusText: 'Bad Request' });
    await vi.advanceTimersByTimeAsync(0);
    expect(failure).not.toBeInstanceOf(ApiError);
    expect(accessToken).not.toHaveBeenCalled();
  });
});
