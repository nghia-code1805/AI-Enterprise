import { ChangeDetectionStrategy, Component } from '@angular/core';
import { ModulePages } from '@core/layout';

/** Trang đầu của phân hệ Quản trị hệ thống: các trang người dùng mở được. */
@Component({
  selector: 'mep-platform-home',
  imports: [ModulePages],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h1>Phân hệ Quản trị hệ thống</h1>
    <mep-module-pages code="platform" />
    <p>Chức năng của phân hệ này ở lõi làm từ GĐ 0; màn hình đang được thêm dần.</p>
  `,
})
export class PlatformHome {}
