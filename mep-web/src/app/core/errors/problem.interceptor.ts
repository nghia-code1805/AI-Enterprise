import { HttpErrorResponse, HttpEvent, HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { catchError, defer, from, Observable, switchMap, throwError } from 'rxjs';
import { isCoreRequest, SILENT_ERRORS } from '../http/http-context';
import { toApiError } from './api-error';
import { UnauthorizedCoordinator } from './unauthorized-coordinator';

/** Mã step-up của lõi (RFC 9470, ADR 0023); trùng `docs/api/ma-loi.md`. */
export const MFA_REQUIRED_CODE = 'MEP-PLT-MFA-REQUIRED';

/**
 * 401 báo cần đăng nhập hai lớp: token vẫn hợp lệ nên **không** làm mới token (refresh token giữ nguyên `acr` và `auth_time`, làm mới không
 * giúp gì) và **không** tự chuyển sang Keycloak (mất dữ liệu đang nhập, `POST` không gửi lại tự động được). Lỗi đi tiếp thành
 * `ApiError`, `ErrorPresenter` hiện nút "Xác thực".
 */
function isStepUpChallenge(error: HttpErrorResponse): boolean {
  const body: unknown = error.error;
  return (
    error.status === 401 &&
    typeof body === 'object' &&
    body !== null &&
    (body as Record<string, unknown>)['code'] === MFA_REQUIRED_CODE
  );
}

/**
 * Đổi `HttpErrorResponse` của **lõi** thành `ApiError`, và xử lý 401:
 *
 * 1. 401 từ lõi: thử làm mới token **một lần** (một lần làm mới dùng chung cho mọi 401 đồng thời), rồi gửi lại request
 *    gốc **đúng một lần** (qua `next` nên chạy lại retry, idempotency và auth với token mới; `POST` giữ nguyên khóa
 *    nên lõi không thực hiện hai lần).
 * 2. 401 `MEP-PLT-MFA-REQUIRED` (cần đăng nhập hai lớp) không qua bước 1 và 3: xem {@link isStepUpChallenge}.
 * 3. Làm mới thất bại, hoặc lần gửi lại vẫn 401: `AuthService.login(URL hiện tại)` một lần (gộp 401 đồng thời) rồi
 *    báo `ApiError` 401. Không bao giờ lặp thêm.
 *
 * Request tới Keycloak hay origin khác không bị đụng: lỗi giữ nguyên `HttpErrorResponse` (thư viện OIDC đọc nó) và
 * 401 ở đó không kích hoạt làm mới hay đăng nhập. Lỗi không phải `HttpErrorResponse` (lỗi lập trình như thiếu
 * `Idempotency-Key`) đi qua nguyên vẹn.
 */
export const problemInterceptor: HttpInterceptorFn = (req, next) => {
  if (!isCoreRequest(req)) {
    return next(req);
  }
  const coordinator = inject(UnauthorizedCoordinator);
  const silent = req.context.get(SILENT_ERRORS);

  const convert = (error: unknown): Observable<never> =>
    error instanceof HttpErrorResponse ? throwError(() => toApiError(error, { silent })) : throwError(() => error);

  /** Lỗi sau khi đã thử làm mới (hoặc đã hết cách): 401 thì đăng nhập một lần; luôn báo ApiError. */
  const giveUp = (error: unknown): Observable<never> => {
    if (error instanceof HttpErrorResponse && error.status === 401 && !isStepUpChallenge(error)) {
      coordinator.requireLogin();
    }
    return convert(error);
  };

  return next(req).pipe(
    catchError((error: unknown): Observable<HttpEvent<unknown>> => {
      if (!(error instanceof HttpErrorResponse) || error.status !== 401 || isStepUpChallenge(error)) {
        return convert(error);
      }
      return from(coordinator.refresh()).pipe(
        switchMap((refreshed) => (refreshed ? defer(() => next(req)).pipe(catchError(giveUp)) : giveUp(error))),
      );
    }),
  );
};
