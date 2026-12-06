import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { AuthService } from '../auth/auth.service';

/**
 * Trang `**`: đường dẫn không có trong ứng dụng. Đứng ngoài shell, không cần đăng nhập.
 *
 * Liên kết sâu tới một phân hệ khi chưa đăng nhập: `requireModule` chặn route (không khớp) trong lúc `login()` đang
 * chuyển sang Keycloak, nên điều hướng rơi xuống `**`. Khi đó (`redirectingToLogin`) trang báo "đang chuyển" thay vì
 * nháy "Không tìm thấy trang".
 */
@Component({
  selector: 'mep-not-found-page',
  imports: [RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (auth.redirectingToLogin()) {
      <p class="mep-standalone" role="status" data-testid="redirecting-login">Đang chuyển tới trang đăng nhập…</p>
    } @else {
      <main class="mep-standalone">
        <h1>Không tìm thấy trang</h1>
        <p>Đường dẫn này không tồn tại hoặc đã được chuyển đi.</p>
        <a routerLink="/">Về trang chủ</a>
      </main>
    }
  `,
})
export class NotFoundPage {
  protected readonly auth = inject(AuthService);
}
