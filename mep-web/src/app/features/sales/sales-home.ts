import { ChangeDetectionStrategy, Component } from '@angular/core';
import { ModulePages } from '@core/layout';

/** Trang đầu của phân hệ Bán hàng: các trang người dùng mở được. */
@Component({
  selector: 'mep-sales-home',
  imports: [ModulePages],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h1>Phân hệ Bán hàng</h1>
    <mep-module-pages code="sales" />
    <p>Chức năng của phân hệ này ở lõi làm từ GĐ 2; màn hình đang được thêm dần.</p>
  `,
})
export class SalesHome {}
