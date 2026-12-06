import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { AuthService } from '../auth/auth.service';

/**
 * Trang `/dang-nhap-loi`: nơi người dùng thấy lỗi khi đăng nhập thất bại hoặc bị chặn vì nghi vòng lặp
 * (`AuthService.loginError`). Đứng ngoài shell và ngoài mọi guard (guard chuyển về đây thay vì để trang trắng). Nút
 * là hành động của người dùng nên gọi `retryLogin()` (vượt cửa sổ chống lặp), không phải `login()` tự động. Thông báo
 * tĩnh, không kèm nội dung lỗi từ máy chủ. Nút "Đăng xuất" để đổi tài khoản khi Keycloak (SSO) tự đăng nhập lại đúng
 * người dùng cũ; `logout()` gọi an toàn cả khi chưa đăng nhập (không bao giờ ném).
 */
@Component({
  selector: 'mep-login-error-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <main class="mep-standalone" data-testid="login-error">
      <h1>Đăng nhập không thành công</h1>
      <p>
        Chưa hoàn tất được việc đăng nhập. Nguyên nhân thường gặp: kết nối tới máy chủ đăng nhập bị gián đoạn hoặc đồng
        hồ máy tính lệch giờ. Hãy thử lại; nếu vẫn lỗi, báo bộ phận hỗ trợ.
      </p>
      @if (auth.loggingOut()) {
        <p role="status" data-testid="signing-out">Đang đăng xuất…</p>
      } @else {
        @if (auth.logoutFailed()) {
          <p role="alert" data-testid="logout-failed">Không đăng xuất được. Hãy thử lại.</p>
        }
        <button type="button" class="mep-button" (click)="retry()">Thử đăng nhập lại</button>
        <button type="button" class="mep-button" (click)="signOut()">
          {{ auth.logoutFailed() ? 'Thử đăng xuất lại' : 'Đăng xuất' }}
        </button>
      }
    </main>
  `,
})
export class LoginErrorPage {
  protected readonly auth = inject(AuthService);

  protected retry(): void {
    this.auth.retryLogin('/');
  }

  protected signOut(): void {
    void this.auth.logout();
  }
}
