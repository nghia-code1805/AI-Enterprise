import { HttpClient, HttpContext, HttpErrorResponse, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting, TestRequest } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { API_BASE_URL } from '@api/api-base-url';
import { SKIP_RETRY } from './http-context';
import { RETRY_JITTER_MS, retryInterceptor } from './retry.interceptor';

const BASE = 'http://localhost:8180';
const URL = `${BASE}/api/me`;

describe('retryInterceptor', () => {
  let http: HttpClient;
  let controller: HttpTestingController;
  let jitter: number;

  beforeEach(() => {
    vi.useFakeTimers();
    jitter = 0;
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([retryInterceptor])),
        provideHttpClientTesting(),
        { provide: API_BASE_URL, useValue: BASE },
        { provide: RETRY_JITTER_MS, useValue: () => jitter },
      ],
    });
    http = TestBed.inject(HttpClient);
    controller = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    controller.verify();
    vi.useRealTimers();
  });

  function fail(req: TestRequest, status: number): void {
    req.flush('x', { status, statusText: 'x' });
  }

  it('GET 503, 503, 200: ba request, cách 500 ms rồi 1000 ms, trả kết quả cuối', async () => {
    let result: unknown;
    http.get(URL).subscribe((value) => (result = value));
    fail(controller.expectOne(URL), 503);
    controller.expectNone(URL);

    await vi.advanceTimersByTimeAsync(499);
    controller.expectNone(URL);
    await vi.advanceTimersByTimeAsync(1);
    fail(controller.expectOne(URL), 503);

    await vi.advanceTimersByTimeAsync(999);
    controller.expectNone(URL);
    await vi.advanceTimersByTimeAsync(1);
    controller.expectOne(URL).flush({ ok: true });
    expect(result).toEqual({ ok: true });
  });

  it('cộng nhiễu 0 đến 250 ms vào độ trễ', async () => {
    jitter = 250;
    http.get(URL).subscribe({ error: () => undefined });
    fail(controller.expectOne(URL), 503);
    await vi.advanceTimersByTimeAsync(749);
    controller.expectNone(URL);
    await vi.advanceTimersByTimeAsync(1);
    fail(controller.expectOne(URL), 503);
    // Dọn hàng chờ: các lần thử lại còn lại.
    await vi.advanceTimersByTimeAsync(60_000);
    controller.match(URL).forEach((req) => fail(req, 503));
  });

  it('lỗi liên tiếp: ban đầu cộng ba lần thử lại (500, 1000, 2000 ms) rồi báo lỗi cuối, không thử thêm', async () => {
    let failure: unknown;
    http.get(URL).subscribe({ error: (error: unknown) => (failure = error) });
    fail(controller.expectOne(URL), 503);
    await vi.advanceTimersByTimeAsync(500);
    fail(controller.expectOne(URL), 502);
    await vi.advanceTimersByTimeAsync(1000);
    fail(controller.expectOne(URL), 504);
    await vi.advanceTimersByTimeAsync(1999);
    controller.expectNone(URL);
    await vi.advanceTimersByTimeAsync(1);
    fail(controller.expectOne(URL), 503);
    await vi.advanceTimersByTimeAsync(60_000);
    controller.expectNone(URL);
    expect(failure).toBeInstanceOf(HttpErrorResponse);
    expect((failure as HttpErrorResponse).status).toBe(503);
  });

  it('status 0 (mất mạng) với GET cũng thử lại', async () => {
    let result: unknown;
    http.get(URL).subscribe((value) => (result = value));
    controller.expectOne(URL).error(new ProgressEvent('error'));
    await vi.advanceTimersByTimeAsync(500);
    controller.expectOne(URL).flush('ok');
    expect(result).toBe('ok');
  });

  it('HEAD cũng thử lại', async () => {
    http.head(URL).subscribe({ error: () => undefined });
    fail(controller.expectOne(URL), 503);
    await vi.advanceTimersByTimeAsync(500);
    controller.expectOne(URL).flush(null);
  });

  it.each([400, 401, 403, 404, 409, 422, 500])('GET %i không thử lại', async (status) => {
    http.get(URL).subscribe({ error: () => undefined });
    fail(controller.expectOne(URL), status);
    await vi.advanceTimersByTimeAsync(60_000);
    controller.expectNone(URL);
  });

  it.each(['POST', 'PUT', 'PATCH', 'DELETE'] as const)(
    '%s 503 chỉ một request (không tự thử lại thao tác ghi)',
    async (method) => {
      http.request(method, URL, { body: {} }).subscribe({ error: () => undefined });
      fail(controller.expectOne(URL), 503);
      await vi.advanceTimersByTimeAsync(60_000);
      controller.expectNone(URL);
    },
  );

  it('SKIP_RETRY: GET 503 chỉ một request', async () => {
    http.get(URL, { context: new HttpContext().set(SKIP_RETRY, true) }).subscribe({ error: () => undefined });
    fail(controller.expectOne(URL), 503);
    await vi.advanceTimersByTimeAsync(60_000);
    controller.expectNone(URL);
  });

  it.each([
    'http://localhost:8280/realms/mep/.well-known/openid-configuration',
    'https://evil.test/api/x',
    'http://localhost:8180/actuator/health',
  ])('GET tới %s (không phải lõi) không thử lại', async (url) => {
    http.get(url).subscribe({ error: () => undefined });
    fail(controller.expectOne(url), 503);
    await vi.advanceTimersByTimeAsync(60_000);
    controller.expectNone(url);
  });

  it('hủy đăng ký trong lúc chờ thì không gửi request thử lại', async () => {
    const subscription = http.get(URL).subscribe({ error: () => undefined });
    fail(controller.expectOne(URL), 503);
    subscription.unsubscribe();
    await vi.advanceTimersByTimeAsync(60_000);
    controller.expectNone(URL);
  });
});
