import type { FieldViolation } from './generated';

/** Mã lỗi chỉ của giao diện (tiền tố `MEP-WEB-`), không có trong `docs/api/ma-loi.md`. */
export const ErrorCodes = {
  /** Không tới được máy chủ: mất mạng, CORS, timeout (status 0). */
  NETWORK: 'MEP-WEB-NETWORK',
  /** Phản hồi lỗi không phải `problem+json` của MEP (HTML của proxy, thân rỗng, JSON lạ). */
  UNEXPECTED: 'MEP-WEB-UNEXPECTED',
} as const;

export interface ApiErrorInit {
  status: number;
  code: string;
  title: string;
  detail: string;
  traceId?: string;
  errors?: readonly FieldViolation[];
  /** Request mang `SILENT_ERRORS`: nơi gọi tự xử lý, giao diện không hiện thông báo chung. */
  silent?: boolean;
  /** Step-up (`MEP-PLT-MFA-REQUIRED`, RFC 9470): mức `acr` máy chủ đòi khi đăng nhập lại. */
  acrValues?: string;
  /** Step-up: tuổi tối đa (giây) của lần đăng nhập gốc. */
  maxAge?: number;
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
  readonly acrValues: string | undefined;
  readonly maxAge: number | undefined;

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
    this.acrValues = init.acrValues;
    this.maxAge = init.maxAge;
  }
}

export function isApiError(value: unknown): value is ApiError {
  return value instanceof ApiError;
}
