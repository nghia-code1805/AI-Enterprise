import { HttpClient, HttpContext, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { API_BASE_URL } from '@api/api-base-url';
import { IDEMPOTENCY_KEY, IdempotencyKeyError, withIdempotencyKey } from './idempotency';
import { idempotencyInterceptor } from './idempotency.interceptor';

const BASE = 'http://localhost:8180';
const KEY = '0193a000-0000-7000-8000-00000000000a';

describe('idempotencyInterceptor', () => {
  let http: HttpClient;
  let controller: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([idempotencyInterceptor])),
        provideHttpClientTesting(),
        { provide: API_BASE_URL, useValue: BASE },
      ],
    });
    http = TestBed.inject(HttpClient);
    controller = TestBed.inject(HttpTestingController);
  });

  afterEach(() => controller.verify());

  it('POST tới lõi có khóa: gắn đúng header Idempotency-Key', () => {
    http.post(`${BASE}/api/sales-orders`, {}, { context: withIdempotencyKey(KEY) }).subscribe();
    const req = controller.expectOne(`${BASE}/api/sales-orders`);
    expect(req.request.headers.get('Idempotency-Key')).toBe(KEY);
    req.flush({});
  });

  it('POST tới lõi không có khóa: lỗi lập trình trước khi gửi, không có request nào', () => {
    let failure: unknown;
    http.post(`${BASE}/api/sales-orders`, {}).subscribe({ error: (error: unknown) => (failure = error) });
    controller.expectNone(`${BASE}/api/sales-orders`);
    expect(failure).toBeInstanceOf(IdempotencyKeyError);
    expect((failure as Error).message).toMatch(/Idempotency-Key/);
  });

  it('tải tệp nhập là đường duy nhất được miễn khóa; đường con của nó vẫn phải có', () => {
    http.post(`${BASE}/api/import-batches`, 'a', { params: { kind: 'ITEM' } }).subscribe();
    const req = controller.expectOne(`${BASE}/api/import-batches?kind=ITEM`);
    expect(req.request.headers.has('Idempotency-Key')).toBe(false);
    req.flush({});

    let failure: unknown;
    http.post(`${BASE}/api/import-batches/1/commit`, null).subscribe({ error: (error: unknown) => (failure = error) });
    controller.expectNone(`${BASE}/api/import-batches/1/commit`);
    expect(failure).toBeInstanceOf(IdempotencyKeyError);
  });

  it('khóa trong context sai dạng (đặt thẳng vào token, bỏ qua withIdempotencyKey): vẫn chặn trước khi gửi', () => {
    let failure: unknown;
    const context = new HttpContext().set(IDEMPOTENCY_KEY, 'có dấu');
    http.post(`${BASE}/api/x`, {}, { context }).subscribe({ error: (error: unknown) => (failure = error) });
    controller.expectNone(`${BASE}/api/x`);
    expect(failure).toBeInstanceOf(IdempotencyKeyError);
  });

  it('header Idempotency-Key tự đặt tay (không qua context) bị chặn, tránh hai giá trị khóa', () => {
    let failure: unknown;
    http
      .post(`${BASE}/api/x`, {}, { headers: { 'Idempotency-Key': 'tay' }, context: withIdempotencyKey(KEY) })
      .subscribe({ error: (error: unknown) => (failure = error) });
    controller.expectNone(`${BASE}/api/x`);
    expect(failure).toBeInstanceOf(IdempotencyKeyError);
  });

  it.each(['GET', 'PUT', 'PATCH', 'DELETE', 'HEAD'] as const)(
    '%s không bao giờ có khóa, kể cả khi context có',
    (method) => {
      http.request(method, `${BASE}/api/x`, { context: withIdempotencyKey(KEY) }).subscribe();
      const req = controller.expectOne(`${BASE}/api/x`);
      expect(req.request.headers.has('Idempotency-Key')).toBe(false);
      req.flush({});
    },
  );

  it.each([
    'http://localhost:8280/realms/mep/protocol/openid-connect/token',
    'https://evil.test/api/x',
    'http://localhost:8180.evil.test/api/x',
    'http://localhost:8180/actuator/health',
  ])('POST tới %s (không phải lõi) không bị đụng: không đòi khóa, không gắn khóa', (url) => {
    http.post(url, 'grant_type=refresh_token', { context: withIdempotencyKey(KEY) }).subscribe();
    const req = controller.expectOne(url);
    expect(req.request.headers.has('Idempotency-Key')).toBe(false);
    req.flush({});

    http.post(url, 'x').subscribe();
    controller.expectOne(url).flush({});
  });
});
