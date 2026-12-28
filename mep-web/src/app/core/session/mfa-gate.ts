import { inject, Injectable } from '@angular/core';
import { Router } from '@angular/router';
import { Notifier } from '@shared/notify/notifier';
import { firstValueFrom } from 'rxjs';
import { AuthService, NOW_MS } from '../auth/auth.service';
import { SessionStore } from './session.store';

/** Lần xác thực hai lớp phải còn hiệu lực ít nhất chừng này thì mới mở màn hình nhập liệu (thiết kế giao diện C1, mục 6.5). */
export const MFA_MIN_REMAINING_MS = 5 * 60_000;

/**
 * `max_age` khi chủ động xác thực lại. Ngắn, để Keycloak hỏi lại thật: gửi thời hạn của lõi (15 phút) thì lần đăng nhập 11 phút
 * trước vẫn được chấp nhận và người dùng quay về với đúng số phút còn lại như cũ.
 */
const FRESH_LOGIN_MAX_AGE_SECONDS = 60;

/**
 * Hỏi xác thực hai lớp **trước** khi mở một màn hình sẽ cần nó (ADR 0023), thay vì để người dùng nhập xong rồi mới bị đòi. Quyền nào
 * cần hai lớp và lần xác thực còn hiệu lực tới lúc nào lấy từ `/api/me`; lõi vẫn kiểm ở mỗi lần gọi.
 */
@Injectable({ providedIn: 'root' })
export class MfaGate {
  private readonly session = inject(SessionStore);
  private readonly auth = inject(AuthService);
  private readonly notifier = inject(Notifier);
  private readonly router = inject(Router);
  private readonly now = inject(NOW_MS);

  /**
   * `true` thì mở được ngay. Sắp hết hạn thì mời xác thực lại, người dùng vẫn được chọn làm tiếp. Đã hết hạn hoặc chưa xác thực thì
   * trả `false`; đồng ý xác thực thì trang chuyển sang nơi đăng nhập rồi quay về đúng địa chỉ hiện tại, và người dùng tự bấm lại.
   */
  async ensure(permission: string): Promise<boolean> {
    const mfa = this.session.me()?.mfa ?? null;
    return mfa === null || !mfa.permissions.includes(permission) ? true : this.require();
  }

  /** Như `ensure`, khi đã biết chắc việc sắp làm cần hai lớp dù mã quyền không nói (duyệt phiếu đảo, duyệt bằng ngoại lệ). */
  async require(): Promise<boolean> {
    const mfa = this.session.me()?.mfa ?? null;
    if (mfa === null) {
      return true;
    }
    const remaining = mfa.validUntil === null ? 0 : Date.parse(mfa.validUntil) - this.now();
    if (remaining >= MFA_MIN_REMAINING_MS) {
      return true;
    }
    const usable = remaining > 0;
    const answer = await firstValueFrom(
      this.notifier.ask({
        title: 'Cần xác thực hai lớp',
        message: usable
          ? 'Lần xác thực hai lớp sắp hết hạn, có thể không kịp lưu. Nên xác thực lại trước khi nhập; sau đó hệ thống đưa bạn về đúng trang này.'
          : 'Việc này cần xác thực hai lớp. Xác thực xong, hệ thống đưa bạn về đúng trang này; hãy bấm lại nút vừa rồi.',
        acceptLabel: 'Xác thực',
        rejectLabel: usable ? 'Làm tiếp, không xác thực' : 'Để sau',
      }),
    );
    if (answer === null) {
      return usable;
    }
    this.auth.stepUp(this.router.url, mfa.acrValues, FRESH_LOGIN_MAX_AGE_SECONDS);
    return false;
  }
}
