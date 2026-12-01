import { HttpErrorResponse } from '@angular/common/http';
import type { FieldViolation } from '@api/generated';

/** Mã lỗi chỉ của giao diện (tiền tố `MEP-WEB-`), không có trong `docs/api/ma-loi.md`. */
export const ErrorCodes = {
  /** Không tới được máy chủ: mất mạng, CORS, timeout (status 0). */
  NETWORK: 'MEP-WEB-NETWORK',
  /** Phản hồi lỗi không phải `problem+json` của MEP (HTML của proxy, thân rỗng, JSON lạ). */
  UNEXPECTED: 'MEP-WEB-UNEXPECTED',
} as const;

/** `MEP-<NHÓM>-<TÊN>` như quy ước ở `docs/api/ma-loi.md`; chặn mã có ký tự lạ trước khi đưa lên giao diện. */
const CODE_PATTERN = /^MEP-[A-Z]{2,4}-[A-Z0-9]+(-[A-Z0-9]+)*$/;
const MAX_TRACE_ID_LENGTH = 128;

export interface ApiErrorInit {
  status: number;
  code: string;
  title: string;
  detail: string;
  traceId?: string;
  errors?: readonly FieldViolation[];
  /** Request mang `SILENT_ERRORS`: nơi gọi tự xử lý, giao diện không hiện thông báo chung. */
  silent?: boolean;
}

/**
 * Lỗi của một lời gọi API, đã chuẩn hóa. `message` là câu tiếng Việt lấy từ `detail`/`title` của máy chủ (hoặc câu
 * của giao diện), không bao giờ là HTML, stack hay thân phản hồi thô.
 */
export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly title: string;
  readonly detail: string;
  readonly traceId: string | undefined;
  readonly errors: readonly FieldViolation[];
  readonly silent: boolean;

  constructor(init: ApiErrorInit) {
    super(init.detail !== '' ? init.detail : init.title !== '' ? init.title : 'Đã xảy ra lỗi.');
    this.name = 'ApiError';
    this.status = init.status;
    this.code = init.code;
    this.title = init.title;
    this.detail = init.detail;
    this.traceId = init.traceId;
    this.errors = init.errors ?? [];
    this.silent = init.silent ?? false;
  }
}

export function isApiError(value: unknown): value is ApiError {
  return value instanceof ApiError;
}

function text(value: unknown): string {
  return typeof value === 'string' ? value : '';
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
  const body: unknown = response.error;
  if (typeof body === 'object' && body !== null && !Array.isArray(body)) {
    const record = body as Record<string, unknown>;
    const code = record['code'];
    if (typeof code === 'string' && CODE_PATTERN.test(code)) {
      const traceId = record['traceId'];
      return new ApiError({
        status,
        code,
        title: text(record['title']),
        detail: text(record['detail']),
        traceId:
          typeof traceId === 'string' && traceId !== '' && traceId.length <= MAX_TRACE_ID_LENGTH ? traceId : undefined,
        errors: violations(record['errors']),
        silent,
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
