import { ChangeDetectionStrategy, Component } from '@angular/core';
import { ModulePages } from '@core/layout';

/** Trang đầu của phân hệ Mua hàng: các trang người dùng mở được. */
@Component({
  selector: 'mep-purchasing-home',
  imports: [ModulePages],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h1>Phân hệ Mua hàng</h1>
    <mep-module-pages code="purchasing" />
    <p>Chức năng của phân hệ này ở lõi làm từ GĐ 2; màn hình đang được thêm dần.</p>
  `,
})
export class PurchasingHome {}
