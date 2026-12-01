import { HttpInterceptorFn } from '@angular/common/http';
import { throwError } from 'rxjs';
import { isCoreRequest } from './http-context';
import { assertValidIdempotencyKey, IDEMPOTENCY_KEY, IdempotencyKeyError } from './idempotency';

/**
 * `POST` tới lõi phải mang `Idempotency-Key` (lõi trả 400 nếu thiếu). Khóa lấy từ `HttpContext` (`withIdempotencyKey`,
 * do `IdempotentCommand` hay nơi gọi sinh mỗi lần người dùng bấm); interceptor **không bao giờ tự sinh khóa**, vì
 * khóa tự sinh theo từng lần gửi sẽ vô nghĩa khi thử lại. Thiếu hoặc sai dạng thì lỗi lập trình, ném trước khi gửi.
 *
 * Chỉ đụng `POST` tới lõi: `GET`/`PUT`/`PATCH`/`DELETE` không bao giờ có khóa; request tới Keycloak (token endpoint
 * `POST`) hay origin khác đi qua nguyên vẹn.
 */
export const idempotencyInterceptor: HttpInterceptorFn = (req, next) => {
  if (req.method !== 'POST' || !isCoreRequest(req)) {
    return next(req);
  }
  if (req.headers.has('Idempotency-Key')) {
    return throwError(
      () => new IdempotencyKeyError('Không tự đặt header Idempotency-Key; dùng withIdempotencyKey(key) trong context.'),
    );
  }
  const key = req.context.get(IDEMPOTENCY_KEY);
  if (key === null) {
    return throwError(
      () =>
        new IdempotencyKeyError('POST tới API của lõi thiếu Idempotency-Key; truyền context withIdempotencyKey(key).'),
    );
  }
  try {
    assertValidIdempotencyKey(key);
  } catch (error) {
    return throwError(() => error);
  }
  return next(req.clone({ setHeaders: { 'Idempotency-Key': key } }));
};
