import { HttpContextToken, HttpRequest } from '@angular/common/http';
import { inject } from '@angular/core';
import { API_BASE_URL } from '@api/api-base-url';
import { isCoreApiUrl } from '../auth/core-api-url';

/** Request này không được tự thử lại (ví dụ polling `GET /api/updates` đã có vòng hỏi riêng). */
export const SKIP_RETRY = new HttpContextToken<boolean>(() => false);

/** Lỗi của request này do nơi gọi tự xử lý: `ErrorPresenter` không hiện thông báo chung. */
export const SILENT_ERRORS = new HttpContextToken<boolean>(() => false);

/**
 * Request có tới API của lõi không (`isCoreApiUrl` với `API_BASE_URL`). Phải gọi trong ngữ cảnh inject (thân
 * interceptor). Mọi interceptor của lõi dùng hàm này để không đụng request tới Keycloak hay origin khác.
 */
export function isCoreRequest(request: HttpRequest<unknown>): boolean {
  return isCoreApiUrl(request.url, inject(API_BASE_URL));
}
