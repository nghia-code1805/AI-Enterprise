import { HttpErrorResponse } from '@angular/common/http';
import { ApiError, ErrorCodes } from '@api/api-error';
import type { FieldViolation } from '@api/generated';

// Lớp lỗi nằm ở `api` (`ApiClient` cũng ném nó); `core/errors` giữ đường import cũ.
export { ApiError, ErrorCodes, isApiError } from '@api/api-error';
export type { ApiErrorInit } from '@api/api-error';

/**
 * Dạng mã lỗi của lõi: đúng mẫu `OpenApiConfiguration` (`^MEP-[A-Z0-9]+(-[A-Z0-9]+)+$`) và `scripts/check-error-codes.mjs`;
 * chặn mã có ký tự lạ trước khi đưa lên giao diện.
 */
const CODE_PATTERN = /^MEP-[A-Z0-9]+(-[A-Z0-9]+)+$/;
const MAX_TRACE_ID_LENGTH = 128;

function text(value: unknown): string {
  return typeof value === 'string' ? value : '';
}

/** `acr_values` của step-up đi thẳng vào URL đăng nhập: chỉ nhận chuỗi ASCII ngắn, không dấu cách. */
const ACR_PATTERN = /^[!-~]{1,64}$/;
const MAX_STEP_UP_AGE_SECONDS = 86_400;

function acrValuesOf(value: unknown): string | undefined {
  return typeof value === 'string' && ACR_PATTERN.test(value) ? value : undefined;
}

function maxAgeOf(value: unknown): number | undefined {
  return typeof value === 'number' && Number.isInteger(value) && value > 0 && value <= MAX_STEP_UP_AGE_SECONDS
    ? value
    : undefined;
}

function violations(value: unknown): FieldViolation[] {
  if (!Array.isArray(value)) {
    return [];
  }
  const result: FieldViolation[] = [];
  for (const item of value as unknown[]) {
    if (typeof item === 'object' && item !== null) {
      const { field, message } = item as Record<string, unknown>;
      if (typeof field === 'string' && typeof message === 'string') {
        result.push({ field, message });
      }
    }
  }
  return result;
}

/** Tải tệp nhận thân dạng `ArrayBuffer` nên lỗi `problem+json` cũng về dạng đó: đọc lại thành JSON, không đọc được thì để nguyên. */
function readableBody(body: unknown): unknown {
  if (!(body instanceof ArrayBuffer)) {
    return body;
  }
  try {
    return JSON.parse(new TextDecoder().decode(body)) as unknown;
  } catch {
    return null;
  }
}

/**
 * Đổi `HttpErrorResponse` thành `ApiError`. `status` lấy từ phản hồi HTTP (không tin thân). Thân phải là đối tượng có
 * `code` đúng dạng `MEP-…` mới được coi là `problem+json` của lõi; còn lại (HTML của proxy, thân rỗng…) là
 * `MEP-WEB-UNEXPECTED`, status 0 là `MEP-WEB-NETWORK`.
 */
export function toApiError(response: HttpErrorResponse, options: { silent?: boolean } = {}): ApiError {
  const silent = options.silent ?? false;
  const { status } = response;
  if (status === 0) {
    return new ApiError({
      status,
      code: ErrorCodes.NETWORK,
      title: 'Không kết nối được',
      detail: 'Không kết nối được tới máy chủ. Kiểm tra mạng rồi thử lại.',
      silent,
    });
  }
  const body: unknown = readableBody(response.error);
  if (typeof body === 'object' && body !== null && !Array.isArray(body)) {
    const record = body as Record<string, unknown>;
    const code = record['code'];
    if (typeof code === 'string' && CODE_PATTERN.test(code)) {
      const traceId = record['traceId'];
      const acrValues = acrValuesOf(record['acr_values']);
      const maxAge = maxAgeOf(record['max_age']);
      return new ApiError({
        status,
        code,
        title: text(record['title']),
        detail: text(record['detail']),
        traceId:
          typeof traceId === 'string' && traceId !== '' && traceId.length <= MAX_TRACE_ID_LENGTH ? traceId : undefined,
        errors: violations(record['errors']),
        silent,
        ...(acrValues === undefined ? {} : { acrValues }),
        ...(maxAge === undefined ? {} : { maxAge }),
      });
    }
  }
  return new ApiError({
    status,
    code: ErrorCodes.UNEXPECTED,
    title: 'Lỗi ngoài dự kiến',
    detail: `Hệ thống phản hồi không đúng dạng mong đợi (mã ${String(status)}). Thử lại sau hoặc báo bộ phận hỗ trợ.`,
    silent,
  });
}
