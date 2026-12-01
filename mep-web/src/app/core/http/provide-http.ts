import { HttpInterceptorFn, provideHttpClient, withInterceptors } from '@angular/common/http';
import { EnvironmentProviders } from '@angular/core';
import { authTokenInterceptor } from '../auth/auth-token.interceptor';
import { problemInterceptor } from '../errors/problem.interceptor';
import { idempotencyInterceptor } from './idempotency.interceptor';
import { retryInterceptor } from './retry.interceptor';

/**
 * Thứ tự interceptor, từ ngoài (gần nơi gọi) vào trong (gần mạng):
 *
 * 1. `problemInterceptor` (ngoài cùng): thấy lỗi **cuối cùng** sau khi retry đã hết cách, đổi thành `ApiError`; khi
 *    gặp 401 thì làm mới token rồi gọi lại `next` (qua cả ba interceptor bên trong, nên request gửi lại mang token
 *    mới và các kiểm tra khóa).
 * 2. `retryInterceptor`: thử lại `GET`/`HEAD`. Phải đứng **trước** `authTokenInterceptor`: mỗi lần thử lại gọi lại
 *    `next` nên token được hỏi lại, không dùng token đã chụp ở lần đầu (token có thể vừa được làm mới).
 * 3. `idempotencyInterceptor`: kiểm khóa của `POST` và gắn header trước khi hỏi token (thiếu khóa thì lỗi mà không
 *    cần token).
 * 4. `authTokenInterceptor` (trong cùng): gắn `Authorization` sát lúc gửi, chỉ cho lõi.
 *
 * Cả bốn đều chỉ đụng request tới lõi (`isCoreApiUrl`), request tới Keycloak (kể cả của thư viện OIDC) đi qua nguyên.
 */
export const MEP_HTTP_INTERCEPTORS: readonly HttpInterceptorFn[] = [
  problemInterceptor,
  retryInterceptor,
  idempotencyInterceptor,
  authTokenInterceptor,
];

/** `HttpClient` với chuỗi interceptor của MEP (xem {@link MEP_HTTP_INTERCEPTORS}); nối vào `app.config.ts` ở Task 13. */
export function provideMepHttp(): EnvironmentProviders {
  return provideHttpClient(withInterceptors([...MEP_HTTP_INTERCEPTORS]));
}
