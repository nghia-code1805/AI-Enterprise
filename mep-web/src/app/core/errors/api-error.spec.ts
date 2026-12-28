import { HttpErrorResponse, HttpHeaders } from '@angular/common/http';
import { ApiError, ErrorCodes, isApiError, toApiError } from './api-error';

function response(status: number, error: unknown, headers: Record<string, string> = {}): HttpErrorResponse {
  return new HttpErrorResponse({
    status,
    statusText: 'x',
    error,
    headers: new HttpHeaders(headers),
    url: 'http://localhost:8180/api/sales-orders',
  });
}

const TRACE = '4bf92f3577b34da6a3ce929d0e0e4736';

describe('toApiError', () => {
  it('step-up: đọc acr_values và max_age hợp lệ từ thân; giá trị lạ bị bỏ', () => {
    const body = (extra: object) => ({ code: 'MEP-PLT-MFA-REQUIRED', title: 't', detail: 'd', ...extra });
    const ok = toApiError(response(401, body({ acr_values: 'mep-mfa', max_age: 900 })));
    expect(ok.acrValues).toBe('mep-mfa');
    expect(ok.maxAge).toBe(900);
    for (const bad of [
      { acr_values: 'mep mfa', max_age: '0' },
      { acr_values: 'a'.repeat(65), max_age: -1 },
      { acr_values: 5, max_age: 1.5 },
      { acr_values: 'xé', max_age: 999_999 },
    ]) {
      const error = toApiError(response(401, body(bad)));
      expect(error.acrValues).toBeUndefined();
      expect(error.maxAge).toBeUndefined();
    }
  });

  it('problem+json đầy đủ thành ApiError đủ trường', () => {
    const error = toApiError(
      response(
        400,
        {
          type: 'urn:mep:problem:MEP-API-VALIDATION',
          title: 'Dữ liệu không hợp lệ',
          status: 400,
          detail: 'Dữ liệu gửi lên có 2 lỗi, xem chi tiết ở từng ô.',
          instance: '/api/sales-orders',
          code: 'MEP-API-VALIDATION',
          traceId: TRACE,
          errors: [
            { field: 'lines[0].quantity', message: 'Số lượng phải lớn hơn 0' },
            { field: 'customerId', message: 'Phải chọn khách hàng' },
          ],
        },
        { 'Content-Type': 'application/problem+json; charset=UTF-8' },
      ),
    );
    expect(error).toBeInstanceOf(ApiError);
    expect(error).toBeInstanceOf(Error);
    expect(error.name).toBe('ApiError');
    expect(error.status).toBe(400);
    expect(error.code).toBe('MEP-API-VALIDATION');
    expect(error.title).toBe('Dữ liệu không hợp lệ');
    expect(error.detail).toBe('Dữ liệu gửi lên có 2 lỗi, xem chi tiết ở từng ô.');
    expect(error.traceId).toBe(TRACE);
    expect(error.errors).toEqual([
      { field: 'lines[0].quantity', message: 'Số lượng phải lớn hơn 0' },
      { field: 'customerId', message: 'Phải chọn khách hàng' },
    ]);
    expect(error.message).toBe('Dữ liệu gửi lên có 2 lỗi, xem chi tiết ở từng ô.');
    expect(error.silent).toBe(false);
  });

  it('thiếu errors thì mặc định mảng rỗng; thiếu traceId thì undefined', () => {
    const error = toApiError(
      response(404, { code: 'MEP-API-NOT-FOUND', title: 'Không tìm thấy', detail: 'Không có.' }),
    );
    expect(error.errors).toEqual([]);
    expect(error.traceId).toBeUndefined();
    expect(error.code).toBe('MEP-API-NOT-FOUND');
  });

  it('status lấy từ phản hồi HTTP, không tin status trong thân', () => {
    const error = toApiError(response(409, { code: 'MEP-API-CONFLICT', status: 200, title: 't', detail: 'd' }));
    expect(error.status).toBe(409);
  });

  it('phần tử errors hỏng (không phải {field, message} chuỗi) bị bỏ, phần tử đúng giữ lại', () => {
    const error = toApiError(
      response(400, {
        code: 'MEP-API-VALIDATION',
        title: 't',
        detail: 'd',
        errors: [null, 'x', { field: 1, message: 'a' }, { field: 'a' }, { field: 'ok', message: 'Sai' }],
      }),
    );
    expect(error.errors).toEqual([{ field: 'ok', message: 'Sai' }]);
  });

  it('errors không phải mảng thì coi là rỗng', () => {
    const error = toApiError(response(400, { code: 'MEP-API-VALIDATION', title: 't', detail: 'd', errors: 'x' }));
    expect(error.errors).toEqual([]);
  });

  it('traceId sai kiểu hoặc quá dài bị bỏ', () => {
    expect(
      toApiError(response(500, { code: 'MEP-API-INTERNAL', title: 't', detail: 'd', traceId: 42 })).traceId,
    ).toBeUndefined();
    expect(
      toApiError(response(500, { code: 'MEP-API-INTERNAL', title: 't', detail: 'd', traceId: 'a'.repeat(200) }))
        .traceId,
    ).toBeUndefined();
  });

  it('HTML của proxy (502) thành MEP-WEB-UNEXPECTED, giữ status, không lộ HTML trong message', () => {
    const html = '<html><body><h1>502 Bad Gateway</h1><script>alert(1)</script></body></html>';
    const error = toApiError(response(502, html, { 'Content-Type': 'text/html' }));
    expect(error.code).toBe(ErrorCodes.UNEXPECTED);
    expect(error.status).toBe(502);
    expect(error.message).not.toContain('<');
    expect(error.message).not.toContain('Bad Gateway');
    expect(error.detail).not.toContain('<');
    expect(error.message).toMatch(/502/);
    expect(error.errors).toEqual([]);
    expect(error.traceId).toBeUndefined();
  });

  it('status 0 (mất mạng, CORS, timeout) thành MEP-WEB-NETWORK', () => {
    const error = toApiError(response(0, new ProgressEvent('error')));
    expect(error.code).toBe(ErrorCodes.NETWORK);
    expect(error.status).toBe(0);
    expect(error.message).toMatch(/kết nối/i);
  });

  it('code của nhóm dài hơn 4 ký tự hay có chữ số (đúng mẫu của lõi) vẫn được nhận', () => {
    const error = toApiError(response(422, { code: 'MEP-ABCDE-X1', title: 't', detail: 'd' }));
    expect(error.code).toBe('MEP-ABCDE-X1');
  });

  it.each([
    ['null', null],
    ['số', 42],
    ['mảng', [{ code: 'MEP-API-INTERNAL' }]],
    ['chuỗi JSON không phải đối tượng', '"x"'],
    ['đối tượng không có code', { title: 't', detail: 'd' }],
    ['code không phải chuỗi', { code: 5 }],
    ['code sai dạng', { code: 'ERR_500', title: 't', detail: 'd' }],
    ['code có ký tự lạ', { code: 'MEP-API-X<script>', title: 't', detail: 'd' }],
  ])('thân %s không phải problem+json của MEP: MEP-WEB-UNEXPECTED', (_name, body) => {
    const error = toApiError(response(500, body));
    expect(error.code).toBe(ErrorCodes.UNEXPECTED);
    expect(error.status).toBe(500);
  });

  it('message lấy từ detail, rồi title; cả hai rỗng thì dùng câu mặc định tiếng Việt', () => {
    expect(toApiError(response(400, { code: 'MEP-API-VALIDATION', title: 'Tiêu đề', detail: '' })).message).toBe(
      'Tiêu đề',
    );
    const fallback = toApiError(response(400, { code: 'MEP-API-VALIDATION', title: '', detail: '' }));
    expect(fallback.message).toMatch(/lỗi/i);
    expect(fallback.message).not.toBe('');
  });

  it('thân ArrayBuffer (tải tệp) vẫn ra đúng mã lỗi của lõi; không đọc được thì là lỗi bất ngờ', () => {
    const encode = (text: string) => {
      const buffer = new ArrayBuffer(new Blob([text]).size);
      new Uint8Array(buffer).set(new TextEncoder().encode(text));
      return buffer;
    };
    expect(toApiError(response(422, encode('{"code":"MEP-BI-TOO-LARGE","detail":"Quá nhiều dòng"}'))).code).toBe(
      'MEP-BI-TOO-LARGE',
    );
    expect(toApiError(response(502, encode('<html>'))).code).toBe('MEP-WEB-UNEXPECTED');
  });

  it('silent theo tùy chọn', () => {
    expect(toApiError(response(500, null), { silent: true }).silent).toBe(true);
  });

  it('isApiError nhận đúng ApiError', () => {
    expect(isApiError(toApiError(response(0, null)))).toBe(true);
    expect(isApiError(new Error('x'))).toBe(false);
    expect(isApiError({ code: 'MEP-API-INTERNAL' })).toBe(false);
    expect(isApiError(null)).toBe(false);
  });
});
