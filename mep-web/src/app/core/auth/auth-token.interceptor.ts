import { HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { API_BASE_URL } from '@api/api-base-url';
import { map, switchMap } from 'rxjs';
import { AuthService } from './auth.service';
import { isCoreApiUrl } from './core-api-url';

/**
 * Gắn `Authorization: Bearer <access token>` chỉ cho request tới API của lõi (`isCoreApiUrl`). Request tới Keycloak
 * (kể cả chính thư viện OIDC gọi token endpoint), origin khác hay đường dẫn không phải `/api/` đi qua không đổi: token
 * không bao giờ rời lõi. Chưa có token thì gửi không kèm header (lõi trả 401, không gắn "Bearer " rỗng).
 */
export const authTokenInterceptor: HttpInterceptorFn = (req, next) => {
  if (!isCoreApiUrl(req.url, inject(API_BASE_URL))) {
    return next(req);
  }
  return inject(AuthService)
    .accessToken()
    .pipe(
      map((token) => (token === '' ? req : req.clone({ setHeaders: { Authorization: `Bearer ${token}` } }))),
      switchMap((request) => next(request)),
    );
};
