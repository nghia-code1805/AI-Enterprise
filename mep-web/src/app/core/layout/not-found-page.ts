import { ChangeDetectionStrategy, Component } from '@angular/core';
import { RouterLink } from '@angular/router';

/** Trang `**`: đường dẫn không có trong ứng dụng. Đứng ngoài shell, không cần đăng nhập. */
@Component({
  selector: 'mep-not-found-page',
  imports: [RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <main class="mep-standalone">
      <h1>Không tìm thấy trang</h1>
      <p>Đường dẫn này không tồn tại hoặc đã được chuyển đi.</p>
      <a routerLink="/">Về trang chủ</a>
    </main>
  `,
})
export class NotFoundPage {}
