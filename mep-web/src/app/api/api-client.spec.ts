import { HttpContext, HttpContextToken, HttpHeaders, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Observable } from 'rxjs';
import { API_BASE_URL } from './api-base-url';
import { ApiClient, OperationData, readETag } from './api-client';
import { ApiError, ErrorCodes } from './api-error';
import type { MeData, MeResponse, MeResponses, UpdatesData, UpdatesResponses } from './generated';

/** Thao tác giả dạng `PUT /api/things/{id}` có thân, để thử thay `{id}` và `If-Match`. */
interface ThingData extends OperationData {
  path: { id: string };
  query?: { q?: string; tags?: string[]; since?: string | null };
  body: { name: string };
  url: '/api/things/{id}';
}
interface ThingResponses {
  200: { id: string };
}

const BASE = 'http://core.test:8180';

describe('ApiClient', () => {
  let client: ApiClient;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), { provide: API_BASE_URL, useValue: BASE }],
    });
    client = TestBed.inject(ApiClient);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('ghép API_BASE_URL với đường dẫn và trả thân phản hồi', () => {
    let received: MeResponse | undefined;
    client.get<MeData, MeResponses>({ url: '/api/me' }).subscribe((me) => (received = me));

    const req = http.expectOne(`${BASE}/api/me`);
    expect(req.request.method).toBe('GET');
    req.flush({ tenantId: null });
    expect(received).toEqual({ tenantId: null });
  });

  it('bỏ dấu gạch chéo cuối của API_BASE_URL', () => {
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), { provide: API_BASE_URL, useValue: '/core/' }],
    });
    TestBed.inject(ApiClient).get<MeData, MeResponses>({ url: '/api/me' }).subscribe();
    TestBed.inject(HttpTestingController).expectOne('/core/api/me').flush({});
  });

  it('gửi nội dung thô của tệp với đúng kiểu đã nêu', () => {
    const content = new Uint8Array([1, 2, 3]).buffer;
    client
      .upload<OperationData, ThingResponses>({ url: '/api/things', query: { kind: 'A' } }, content, 'text/csv')
      .subscribe();
    const { request } = http.expectOne(`${BASE}/api/things?kind=A`);
    expect(request.method).toBe('POST');
    expect(request.body).toBe(content);
    expect(request.headers.get('Content-Type')).toBe('text/csv');
  });

  it('thay {id} bằng giá trị đã mã hóa URL', () => {
    client.get<ThingData, ThingResponses>({ url: '/api/things/{id}', path: { id: 'a/b c?#' } }).subscribe();
    http.expectOne(`${BASE}/api/things/a%2Fb%20c%3F%23`).flush({ id: 'x' });
  });

  it('báo lỗi khi thiếu tham số đường dẫn, không gửi request', () => {
    let error: unknown;
    client
      .get<ThingData, ThingResponses>({ url: '/api/things/{id}', path: {} as { id: string } })
      .subscribe({ error: (e: unknown) => (error = e) });
    expect(error).toBeInstanceOf(Error);
    expect((error as Error).message).toContain('{id}');
    http.expectNone(() => true);
  });

  it.each(['', '.', '..'])('từ chối giá trị đường dẫn %j (đi lên thư mục hoặc rỗng), không gửi request', (id) => {
    let error: unknown;
    client
      .get<ThingData, ThingResponses>({ url: '/api/things/{id}', path: { id } })
      .subscribe({ error: (e: unknown) => (error = e) });
    expect(error).toBeInstanceOf(Error);
    expect((error as Error).message).toContain('{id}');
    http.expectNone(() => true);
  });

  it('bỏ query undefined và null; mảng thành nhiều tham số', () => {
    client
      .get<ThingData, ThingResponses>({
        url: '/api/things/{id}',
        path: { id: '1' },
        query: { q: undefined, since: null, tags: ['a', 'b'] },
      })
      .subscribe();
    const req = http.expectOne((r) => r.url === `${BASE}/api/things/1`);
    expect(req.request.params.keys()).toEqual(['tags']);
    expect(req.request.params.getAll('tags')).toEqual(['a', 'b']);
    req.flush({ id: '1' });
  });

  it('giữ chuỗi rỗng trong query nhưng không có query khi mọi giá trị rỗng', () => {
    client.get<UpdatesData, UpdatesResponses>({ url: '/api/updates', query: { since: undefined } }).subscribe();
    const empty = http.expectOne(`${BASE}/api/updates`);
    expect(empty.request.params.keys()).toEqual([]);
    empty.flush({});

    client.get<UpdatesData, UpdatesResponses>({ url: '/api/updates', query: { since: '' } }).subscribe();
    const blank = http.expectOne((r) => r.url === `${BASE}/api/updates`);
    expect(blank.request.params.get('since')).toBe('');
    blank.flush({});
  });

  it('giữ nguyên chuỗi số lớn trong query (không ép số)', () => {
    client
      .get<UpdatesData, UpdatesResponses>({ url: '/api/updates', query: { since: '9007199254740993' } })
      .subscribe();
    const req = http.expectOne((r) => r.url.endsWith('/api/updates'));
    expect(req.request.params.get('since')).toBe('9007199254740993');
    req.flush({});
  });

  it('getWithETag đọc ETag nguyên dạng, cả dấu nháy', () => {
    let result: { body: MeResponse; etag: string } | undefined;
    client.getWithETag<MeData, MeResponses>({ url: '/api/me' }).subscribe((r) => (result = r));
    http.expectOne(`${BASE}/api/me`).flush({ name: 'x' }, { headers: { ETag: '"3"' } });
    expect(result?.etag).toBe('"3"');
    expect(result?.body).toEqual({ name: 'x' });
  });

  it.each([
    ['không có ETag', {}],
    ['ETag rỗng', { ETag: '' }],
    ['ETag chỉ có khoảng trắng', { ETag: '   ' }],
  ])(
    'getWithETag báo ApiError MEP-WEB-UNEXPECTED khi phản hồi %s (không để If-Match rỗng lọt đi)',
    (_name, headers) => {
      let error: unknown;
      client.getWithETag<MeData, MeResponses>({ url: '/api/me' }).subscribe({ error: (e: unknown) => (error = e) });
      http.expectOne(`${BASE}/api/me`).flush({}, { headers });
      expect(error).toBeInstanceOf(ApiError);
      expect((error as ApiError).code).toBe(ErrorCodes.UNEXPECTED);
      expect((error as ApiError).status).toBe(200);
    },
  );

  it('readETag trả ETag nguyên dạng, ném ApiError khi thiếu hay rỗng', () => {
    expect(readETag(new HttpHeaders({ ETag: '"3"' }), 200, '/x')).toBe('"3"');
    expect(readETag(new HttpHeaders({ ETag: 'W/"3"' }), 200, '/x')).toBe('W/"3"');
    expect(() => readETag(new HttpHeaders(), 201, '/x')).toThrow(ApiError);
    expect(() => readETag(new HttpHeaders({ ETag: ' ' }), 201, '/x')).toThrow(ApiError);
  });

  it('ifMatch đặt header If-Match nguyên văn; không có ifMatch thì không có header', () => {
    client
      .put<ThingData, ThingResponses>(
        { url: '/api/things/{id}', path: { id: '1' }, body: { name: 'a' } },
        { ifMatch: '"3"' },
      )
      .subscribe();
    const withHeader = http.expectOne(`${BASE}/api/things/1`);
    expect(withHeader.request.method).toBe('PUT');
    expect(withHeader.request.headers.get('If-Match')).toBe('"3"');
    expect(withHeader.request.body).toEqual({ name: 'a' });
    withHeader.flush({ id: '1' });

    client
      .put<ThingData, ThingResponses>({ url: '/api/things/{id}', path: { id: '1' }, body: { name: 'b' } })
      .subscribe();
    const without = http.expectOne(`${BASE}/api/things/1`);
    expect(without.request.headers.has('If-Match')).toBe(false);
    without.flush({ id: '1' });
  });

  it('delete và patch cũng nhận ifMatch', () => {
    client
      .delete<ThingData, ThingResponses>({ url: '/api/things/{id}', path: { id: '1' } }, { ifMatch: '"4"' })
      .subscribe();
    const del = http.expectOne(`${BASE}/api/things/1`);
    expect(del.request.method).toBe('DELETE');
    expect(del.request.headers.get('If-Match')).toBe('"4"');
    del.flush(null);

    client
      .patch<ThingData, ThingResponses>(
        { url: '/api/things/{id}', path: { id: '1' }, body: { name: 'c' } },
        { ifMatch: '"5"' },
      )
      .subscribe();
    const patch = http.expectOne(`${BASE}/api/things/1`);
    expect(patch.request.method).toBe('PATCH');
    expect(patch.request.headers.get('If-Match')).toBe('"5"');
    patch.flush({ id: '1' });
  });

  it('post gửi thân JSON và không tự thêm Idempotency-Key (việc của chỗ gọi)', () => {
    client
      .post<ThingData, ThingResponses>({ url: '/api/things/{id}', path: { id: '1' }, body: { name: 'a' } })
      .subscribe();
    const req = http.expectOne(`${BASE}/api/things/1`);
    expect(req.request.method).toBe('POST');
    expect(req.request.headers.has('Idempotency-Key')).toBe(false);
    req.flush({ id: '1' });
  });

  it('HttpContext đi qua nguyên vẹn tới request', () => {
    const token = new HttpContextToken<string>(() => 'mặc định');
    const context = new HttpContext().set(token, 'tùy chọn');
    client.get<MeData, MeResponses>({ url: '/api/me' }, { context }).subscribe();
    const req = http.expectOne(`${BASE}/api/me`);
    expect(req.request.context.get(token)).toBe('tùy chọn');
    req.flush({});
  });

  describe('ghi kèm ETag và tải tệp', () => {
    it('postWithETag trả thân, ETag nguyên dạng và mã HTTP', () => {
      const got = vi.fn();
      client
        .postWithETag<ThingData, ThingResponses>({ url: '/api/things/{id}', path: { id: '1' }, body: { name: 'a' } })
        .subscribe(got);
      const req = http.expectOne(`${BASE}/api/things/1`);
      expect(req.request.method).toBe('POST');
      req.flush({ id: '1' }, { status: 202, statusText: 'x', headers: { ETag: '"4"' } });
      expect(got).toHaveBeenCalledExactlyOnceWith({ body: { id: '1' }, etag: '"4"', status: 202 });
    });

    it('putWithETag gửi If-Match; phản hồi thiếu ETag là lỗi chứ không im lặng', () => {
      const failed = vi.fn();
      client
        .putWithETag<ThingData, ThingResponses>(
          { url: '/api/things/{id}', path: { id: '1' }, body: { name: 'a' } },
          { ifMatch: '"3"' },
        )
        .subscribe({ error: failed });
      const req = http.expectOne(`${BASE}/api/things/1`);
      expect(req.request.headers.get('If-Match')).toBe('"3"');
      req.flush({ id: '1' });
      expect(failed).toHaveBeenCalledOnce();
    });

    it.each([
      ["attachment; filename*=UTF-8''B%C3%A1o%20c%C3%A1o.xlsx", 'Báo cáo.xlsx'],
      ['attachment; filename="bao-cao.xlsx"', 'bao-cao.xlsx'],
      [null, null],
    ])('download: Content-Disposition %s cho tên tệp %s', (header, name) => {
      let file: { blob: Blob; fileName: string | null } | undefined;
      client.download({ url: '/api/file' }).subscribe((got) => (file = got));
      http
        .expectOne(`${BASE}/api/file`)
        .flush(new ArrayBuffer(3), { headers: header === null ? {} : { 'Content-Disposition': header } });
      expect(file?.fileName).toBe(name);
      expect(file?.blob.size).toBe(3);
    });
  });

  describe('kiểu', () => {
    it('get trả Observable của thân phản hồi thành công, trường nullable là string | null', () => {
      const call = client.get<MeData, MeResponses>({ url: '/api/me' });
      expectTypeOf(call).toEqualTypeOf<Observable<MeResponse>>();
      expectTypeOf<MeResponse['tenantId']>().toEqualTypeOf<string | null>();
      expectTypeOf<MeResponse['tenantName']>().toEqualTypeOf<string | null>();
      expectTypeOf<MeResponse['name']>().toEqualTypeOf<string>();
      call.subscribe();
      http.expectOne(`${BASE}/api/me`).flush({});
    });

    it('url của thao tác được kiểm theo kiểu sinh ra', () => {
      // @ts-expect-error url của MeData là /api/me, không phải /api/updates
      const wrong = client.get<MeData, MeResponses>({ url: '/api/updates' });
      wrong.subscribe();
      http.expectOne(() => true).flush({});
    });
  });
});
