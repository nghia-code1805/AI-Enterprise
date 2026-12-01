import { HttpErrorResponse } from '@angular/common/http';
import { ApiError, ErrorCodes, toApiError } from '../errors/api-error';

/**
 * Đưa mọi giá trị lỗi của một lời gọi về `ApiError` để đặt vào state của kho. Qua interceptor thì đã là `ApiError`;
 * `HttpErrorResponse` (không qua interceptor, ví dụ test) được đổi bằng `toApiError`; còn lại (lỗi lập trình như
 * `IdempotencyKeyError`, ngoại lệ trong `load`) thành `MEP-WEB-UNEXPECTED` kèm log `console.error` cho lập trình viên:
 * thông điệp gốc không bao giờ lên màn hình.
 */
export function toStoreError(error: unknown): ApiError {
  if (error instanceof ApiError) {
    return error;
  }
  if (error instanceof HttpErrorResponse) {
    return toApiError(error);
  }
  console.error('Lỗi không phải ApiError trong kho dữ liệu.', error);
  return new ApiError({
    status: 0,
    code: ErrorCodes.UNEXPECTED,
    title: 'Lỗi ngoài dự kiến',
    detail: 'Đã xảy ra lỗi ngoài dự kiến. Thử lại sau hoặc báo bộ phận hỗ trợ.',
  });
}
