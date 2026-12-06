import { computed, effect, inject, Injectable, Injector, untracked } from '@angular/core';
import { Router } from '@angular/router';
import { LOGIN_ERROR_PATH } from '../auth/auth.guard';
import { AuthService } from '../auth/auth.service';
import { SessionStore } from '../session/session.store';
import { UpdatesService } from '../updates/updates.service';

/**
 * Trình tự khởi động sau khi cấu hình đã nạp (đăng ký bằng `provideAppInitializer` ở `app.config.ts`):
 *
 * 1. `AuthService.init()` (`checkAuth`: xử lý callback `?code=…&state=…`) — chờ xong rồi ứng dụng mới dựng. Không còn
 *    `provideAppInitializer` thứ hai gọi `init()` vì các initializer chạy song song và hai lần `checkAuth` xử lý callback hai lần.
 * 2. Đã đăng nhập thì tải phiên (`SessionStore.load()`, `GET /api/me`). Vòng polling (`UpdatesService`) bật khi **đã đăng
 *    nhập và phiên `ready`** (theo trạng thái, không theo đường tải: phiên hồi từ `error` qua `ensureLoaded()` của guard
 *    cũng bật), tắt (giữ `version`) khi một trong hai không còn; `start()` đã chống bật đôi. **Không chờ** tải phiên trong
 *    `init()`: `/api/me` chậm hay lỗi không được làm trắng màn hình; shell hiện "đang tải" hoặc "không tải được" kèm nút
 *    "Tải lại" ({@link reloadSession}). Lỗi tải không tự thử lại (không vòng lặp).
 * 3. Mất đăng nhập (đăng xuất, refresh token bị từ chối) thì dừng polling, quên `version` (người kế tiếp không được
 *    hỏi với mốc của người trước) và xóa phiên.
 * 4. `loginError` bật (callback hỏng, hay 401 ở lõi bị cửa sổ chống lặp chặn) thì chuyển sang `/dang-nhap-loi`, vì
 *    guard chỉ thấy các lần điều hướng chứ không thấy lỗi xảy ra giữa chừng.
 */
@Injectable({ providedIn: 'root' })
export class AppBootstrap {
  private readonly auth = inject(AuthService);
  private readonly session = inject(SessionStore);
  private readonly updates = inject(UpdatesService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private watching = false;

  /** Không bao giờ từ chối. */
  async init(): Promise<void> {
    await this.auth.init();
    this.watch();
  }

  /** Tải lại phiên (nút "Tải lại"); polling tự bật khi phiên `ready`. Không bao giờ từ chối. */
  async reloadSession(): Promise<void> {
    try {
      await this.session.load();
    } catch {
      // Không ghi thông điệp gốc: có thể chứa dữ liệu của máy chủ.
      console.error('Không tải được phiên làm việc.');
    }
  }

  private watch(): void {
    if (this.watching) {
      return;
    }
    this.watching = true;
    effect(
      () => {
        const authenticated = this.auth.isAuthenticated();
        untracked(() => {
          if (authenticated) {
            void this.reloadSession();
          } else {
            this.updates.stop({ resetVersion: true });
            this.session.clear();
          }
        });
      },
      { injector: this.injector },
    );
    const polling = computed(() => this.auth.isAuthenticated() && this.session.status() === 'ready');
    effect(
      () => {
        const active = polling();
        untracked(() => (active ? this.updates.start() : this.updates.stop()));
      },
      { injector: this.injector },
    );
    effect(
      () => {
        if (this.auth.loginError()) {
          untracked(() => void this.router.navigateByUrl(LOGIN_ERROR_PATH, { replaceUrl: true }));
        }
      },
      { injector: this.injector },
    );
  }
}
