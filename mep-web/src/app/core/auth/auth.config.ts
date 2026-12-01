import { EnvironmentProviders, inject, makeEnvironmentProviders, provideAppInitializer } from '@angular/core';
import { LogLevel, OpenIdConfiguration, provideAuth } from 'angular-auth-oidc-client';
import { AppConfig, assertValidScope } from '../config/app-config';
import { AuthService } from './auth.service';

/**
 * Cấu hình `angular-auth-oidc-client` cho client công khai `mep-web` (ADR 0013, ADR 0018): authorization code + PKCE,
 * làm mới bằng refresh token xoay vòng (realm đặt `revokeRefreshToken`, dùng lại 0 lần), không xin `offline_access`.
 *
 * - `redirectUrl` và `postLogoutRedirectUri` là `${origin}/` (có `/` cuối) để khớp mẫu `…/*` đã đăng ký ở realm.
 * - `secureRoutes: []`: không dùng interceptor của thư viện; `authTokenInterceptor` tự quyết URL nào nhận token.
 * - `logLevel` không thấp hơn `Warn`: mức `Debug` của thư viện in cả access token ra console.
 * - Token nằm ở `sessionStorage` (lưu trữ mặc định của thư viện), xem ADR 0018, quyết định 3.
 *
 * @param origin origin của giao diện, mặc định `window.location.origin` (tham số để test).
 */
export function buildOidcConfig(config: AppConfig, origin: string = window.location.origin): OpenIdConfiguration {
  assertValidScope(config.oidc.scope);
  return {
    authority: config.oidc.authority,
    clientId: config.oidc.clientId,
    scope: config.oidc.scope,
    responseType: 'code',
    redirectUrl: `${origin}/`,
    postLogoutRedirectUri: `${origin}/`,
    silentRenew: true,
    useRefreshToken: true,
    renewTimeBeforeTokenExpiresInSeconds: 30,
    ignoreNonceAfterRefresh: true,
    // Không xin offline_access có chủ ý: tắt lời nhắc của thư viện (refresh token gắn phiên SSO của Keycloak).
    disableRefreshTokenOfflineAccessScopeWarning: true,
    // AuthService sở hữu mọi điều hướng sau callback; mặc định thư viện tự về "/" (thành công) hay "/unauthorized"
    // (thất bại) và đua với `init()`, và callback hỏng bền vững sẽ lặp vô hạn qua SSO của Keycloak.
    triggerAuthorizationResultEvent: true,
    autoUserInfo: false,
    secureRoutes: [],
    logLevel: LogLevel.Error,
  };
}

/**
 * Bộ provider đăng nhập: thư viện OIDC cấu hình từ `config.json` và một app initializer gọi `AuthService.init()`
 * (`checkAuth`: xử lý callback `?code=…&state=…` rồi về `returnUrl`) trước khi giao diện dựng. Thiếu initializer thì
 * callback không được xử lý và người dùng đăng nhập xong vẫn bị coi là chưa đăng nhập.
 */
export function provideMepAuth(config: AppConfig): EnvironmentProviders {
  return makeEnvironmentProviders([
    provideAuth({ config: buildOidcConfig(config) }),
    provideAppInitializer(() => inject(AuthService).init()),
  ]);
}
