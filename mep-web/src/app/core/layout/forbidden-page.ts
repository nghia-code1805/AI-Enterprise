import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { AppBootstrap } from '../bootstrap/app-bootstrap';
import { SessionStore } from '../session/session.store';

/**
 * Trang `/khong-co-quyen`. Guard quyền coi phiên không tải được (lỗi mạng khi gọi `/api/me`) như không có quyền, nên
 * khi phiên ở trạng thái lỗi trang nói đúng điều đó và có nút "Tải lại", để người dùng không hiểu nhầm là bị từ chối.
 */
@Component({
  selector: 'mep-forbidden-page',
  imports: [RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (session.status() === 'error') {
      <h1>Không tải được thông tin tài khoản</h1>
      <p>Chưa kiểm tra được quyền của bạn do lỗi kết nối. Thử tải lại.</p>
      <button type="button" class="mep-button" (click)="reload()">Tải lại</button>
    } @else {
      <h1>Không có quyền truy cập</h1>
      <p>Tài khoản của bạn chưa được cấp quyền cho chức năng này. Liên hệ quản trị viên nếu bạn cần dùng.</p>
      <a routerLink="/">Về trang chủ</a>
    }
  `,
})
export class ForbiddenPage {
  protected readonly session = inject(SessionStore);
  private readonly bootstrap = inject(AppBootstrap);
  private readonly router = inject(Router);

  protected async reload(): Promise<void> {
    await this.bootstrap.reloadSession();
    if (this.session.status() === 'ready') {
      await this.router.navigateByUrl('/');
    }
  }
}
