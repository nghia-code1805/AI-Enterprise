import { ApplicationConfig, inject, provideAppInitializer, provideBrowserGlobalErrorListeners } from '@angular/core';
import { provideRouter, withComponentInputBinding } from '@angular/router';
import { type MepUiOptions, provideMepUi } from '@ui/shell';
import { routes } from './app.routes';
import { MODULE_CATALOG } from './app.modules';
import { provideMepAuth } from './core/auth/auth.config';
import { AppBootstrap } from './core/bootstrap/app-bootstrap';
import { AppConfig, provideAppConfig } from './core/config/app-config';
import { provideViLocale } from './core/config/locale';
import { provideMepHttp } from './core/http/provide-http';
import { APP_MODULES } from './core/layout/app-module';
import { providePermissions } from './core/session/provide-permissions';

/**
 * Providers của ứng dụng, dựng từ cấu hình chạy đã nạp (`/config.json`, xem `main.ts`).
 *
 * - `provideMepHttp()`: chuỗi interceptor `problem → retry → idempotency → auth` (xem `provide-http.ts`).
 * - `provideMepAuth`: thư viện OIDC; `AuthService.init()` do `AppBootstrap.init()` gọi (app initializer duy nhất).
 * - `provideMepUi`: PrimeNG, `Notifier`; khóa giấy phép PrimeUI lấy từ cấu hình (không bao giờ ghi vào mã nguồn).
 * - `PERMISSIONS` cho `*mepCan` từ `SessionStore`; `API_BASE_URL` và `APP_CONFIG` từ cấu hình.
 */
/** Tùy chọn `mep-ui` từ cấu hình chạy: chỉ khi có `primeLicenseKey` mới đặt `licenseKey` (không bao giờ ghi vào mã nguồn). */
export function mepUiOptions(config: AppConfig): MepUiOptions {
  return config.primeLicenseKey === undefined ? {} : { licenseKey: config.primeLicenseKey };
}

export function buildAppConfig(config: AppConfig): ApplicationConfig {
  return {
    providers: [
      provideBrowserGlobalErrorListeners(),
      provideAppConfig(config),
      provideRouter(routes, withComponentInputBinding()),
      provideMepHttp(),
      provideMepAuth(config),
      provideMepUi(mepUiOptions(config)),
      provideViLocale(),
      providePermissions(),
      { provide: APP_MODULES, useValue: MODULE_CATALOG },
      provideAppInitializer(() => inject(AppBootstrap).init()),
    ],
  };
}
