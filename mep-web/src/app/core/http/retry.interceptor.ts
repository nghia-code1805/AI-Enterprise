import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { inject, InjectionToken } from '@angular/core';
import { defer, retry, throwError, timer } from 'rxjs';
import { isCoreRequest, SKIP_RETRY } from './http-context';

/** Nhiễu cộng vào độ trễ, 0–250 ms (tránh mọi tab thử lại cùng lúc); tiêm được để test. */
export const RETRY_JITTER_MS = new InjectionToken<() => number>('RETRY_JITTER_MS', {
  providedIn: 'root',
  factory: () => () => Math.random() * 250,
});

/** Số lần thử lại tối đa sau lần gửi đầu (tối đa 4 request). */
export const MAX_RETRIES = 3;
/** Độ trễ gốc: lần thử lại thứ n chờ `500·2^n` ms (500, 1000, 2000). */
export const BASE_DELAY_MS = 500;

/** 0 mất mạng; 502/503/504 máy chủ hoặc proxy tạm thời không phục vụ. 500 không thử lại (lỗi lập trình hay dữ liệu). */
const RETRYABLE_STATUS = new Set([0, 502, 503, 504]);

/**
 * Thử lại tự động chỉ cho `GET`/`HEAD` tới lõi (đọc, không đổi dữ liệu) khi status 0, 502, 503, 504, trừ request có
 * `SKIP_RETRY`. Thao tác ghi không bao giờ tự thử lại ở đây (dùng `IdempotentCommand.retry()` cùng khóa).
 *
 * Mỗi lần thử lại gọi lại `next(req)` (qua `defer`) nên các interceptor đứng **sau** nó (idempotency, auth) chạy lại:
 * request thử lại mang token hiện tại, không phải token đã chụp ở lần đầu. Vì vậy trong chuỗi, retry phải đứng
 * trước `authTokenInterceptor` (xem `provideMepHttp`).
 */
export const retryInterceptor: HttpInterceptorFn = (req, next) => {
  if ((req.method !== 'GET' && req.method !== 'HEAD') || req.context.get(SKIP_RETRY) || !isCoreRequest(req)) {
    return next(req);
  }
  const jitter = inject(RETRY_JITTER_MS);
  return defer(() => next(req)).pipe(
    retry({
      count: MAX_RETRIES,
      delay: (error: unknown, retryCount: number) =>
        error instanceof HttpErrorResponse && RETRYABLE_STATUS.has(error.status)
          ? timer(BASE_DELAY_MS * 2 ** (retryCount - 1) + jitter())
          : throwError(() => error),
    }),
  );
};
