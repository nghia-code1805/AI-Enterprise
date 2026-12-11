import { inject, Injectable } from '@angular/core';
import { Router } from '@angular/router';
import { AuthService, NOW_MS, REDIRECT_WAIT_MS } from '../auth/auth.service';

/**
 * Điều phối 401 từ lõi cho `problemInterceptor`:
 *
 * - {@link refresh}: làm mới token; nhiều 401 đồng thời dùng chung một lần làm mới (single-flight nằm ở
 *   `AuthService.refreshSession`).
 * - {@link requireLogin}: gọi `AuthService.login(URL đích của lần điều hướng đang chạy, không thì URL hiện tại)` **một lần** cho cả loạt 401 đồng thời. Trong
 *   {@link REDIRECT_WAIT_MS} sau lần gọi trước thì không gọi nữa (trang đang rời đi); quá hạn mà trang vẫn còn thì cho
 *   gọi lại, và `AuthService` (cửa sổ 30 giây, `loginError`) quyết định có chuyển nữa hay không. Dùng `login()` tự
 *   động, không phải `retryLogin()` (dành cho cú bấm của người dùng).
 */
@Injectable({ providedIn: 'root' })
export class UnauthorizedCoordinator {
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly now = inject(NOW_MS);
  private lastLoginAt: number | null = null;

  refresh(): Promise<boolean> {
    return this.auth.refreshSession();
  }

  requireLogin(): void {
    const now = this.now();
    if (this.lastLoginAt !== null && now - this.lastLoginAt < REDIRECT_WAIT_MS) {
      return;
    }
    this.lastLoginAt = now;
    this.auth.login(this.currentTarget());
  }

  /** Đăng nhập lại ở mức `acrValues` và trong `maxAge` giây (step-up); quay về trang hiện tại. */
  stepUp(acrValues: string, maxAge: number): void {
    this.auth.stepUp(this.currentTarget(), acrValues, maxAge);
  }

  /** URL đích của lần điều hướng đang chạy nếu có (người dùng vừa bấm sang trang khác), không thì URL hiện tại. */
  private currentTarget(): string {
    const target = this.router.currentNavigation()?.extractedUrl;
    return target === undefined ? this.router.url : this.router.serializeUrl(target);
  }
}
