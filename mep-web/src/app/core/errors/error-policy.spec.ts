import { ApiError } from './api-error';
import { ERROR_POLICY, policyKindFor } from './error-policy';

function apiError(status: number, code: string): ApiError {
  return new ApiError({ status, code, title: 't', detail: 'd' });
}

describe('ERROR_POLICY', () => {
  // Bảng đầy đủ so với docs/api/ma-loi.md do `npm run check:error-codes` kiểm (nằm trong `verify`); ở đây khóa nghĩa.
  it.each([
    ['MEP-API-VALIDATION', 'field-errors'],
    ['MEP-API-MALFORMED-BODY', 'programming-error'],
    ['MEP-API-INVALID-PARAMETER', 'programming-error'],
    ['MEP-API-IDEMPOTENCY-KEY-INVALID', 'programming-error'],
    ['MEP-API-REQUEST-REJECTED', 'show-detail'],
    ['MEP-API-UNAUTHENTICATED', 'relogin'],
    ['MEP-API-FORBIDDEN', 'forbidden'],
    ['MEP-API-NOT-FOUND', 'not-found'],
    ['MEP-API-METHOD-NOT-ALLOWED', 'programming-error'],
    ['MEP-API-NOT-ACCEPTABLE', 'programming-error'],
    ['MEP-API-CONFLICT', 'conflict-reload'],
    ['MEP-API-DATA-INTEGRITY', 'show-detail'],
    ['MEP-API-IDEMPOTENCY-IN-PROGRESS', 'retry-same-key'],
    ['MEP-API-PAYLOAD-TOO-LARGE', 'show-detail'],
    ['MEP-API-UNSUPPORTED-MEDIA-TYPE', 'programming-error'],
    ['MEP-API-IDEMPOTENCY-KEY-REUSED', 'programming-error'],
    ['MEP-API-PRECONDITION-REQUIRED', 'programming-error'],
    ['MEP-API-INTERNAL', 'show-detail'],
    ['MEP-API-BUSY', 'busy-retry'],
    ['MEP-PLT-DOCUMENT-INVALID-STATE', 'document-state-reload'],
    ['MEP-PLT-SELF-APPROVAL', 'self-approval'],
    ['MEP-PLT-NUMBERING-UNAVAILABLE', 'numbering-unavailable'],
    ['MEP-WEB-NETWORK', 'busy-retry'],
    ['MEP-WEB-UNEXPECTED', 'show-detail'],
  ] as const)('%s xử lý theo %s', (code, kind) => {
    expect(ERROR_POLICY[code]).toBe(kind);
  });
});

describe('policyKindFor', () => {
  it('mã có trong bảng: theo bảng, bất kể status', () => {
    expect(policyKindFor(apiError(409, 'MEP-API-CONFLICT'))).toBe('conflict-reload');
    expect(policyKindFor(apiError(500, 'MEP-API-CONFLICT'))).toBe('conflict-reload');
  });

  it.each([
    [401, 'relogin'],
    [403, 'forbidden'],
    [404, 'not-found'],
    [400, 'show-detail'],
    [409, 'show-detail'],
    [422, 'show-detail'],
    [503, 'busy-retry'],
    [500, 'show-detail'],
    [502, 'busy-retry'],
    [504, 'busy-retry'],
  ] as const)('mã lạ (module mới hơn giao diện) với status %i: rơi về %s', (status, kind) => {
    expect(policyKindFor(apiError(status, 'MEP-SAL-MOI-CHUA-BIET'))).toBe(kind);
  });

  it.each([
    [502, 'busy-retry'],
    [503, 'busy-retry'],
    [504, 'busy-retry'],
    [401, 'relogin'],
    [403, 'forbidden'],
    [404, 'not-found'],
    [500, 'show-detail'],
    [400, 'show-detail'],
  ] as const)(
    'MEP-WEB-UNEXPECTED (thân không phải problem+json, ví dụ HTML của proxy) với status %i: theo status trước, rơi về %s',
    (status, kind) => {
      expect(policyKindFor(apiError(status, 'MEP-WEB-UNEXPECTED'))).toBe(kind);
    },
  );

  it('MEP-WEB-NETWORK vẫn là busy-retry', () => {
    expect(policyKindFor(apiError(0, 'MEP-WEB-NETWORK'))).toBe('busy-retry');
  });

  it('mã lạ trùng tên thuộc tính của Object không bị coi là có trong bảng', () => {
    expect(policyKindFor(apiError(400, 'constructor'))).toBe('show-detail');
    expect(policyKindFor(apiError(400, '__proto__'))).toBe('show-detail');
    expect(policyKindFor(apiError(400, 'toString'))).toBe('show-detail');
  });
});
