import { ChangeDetectionStrategy, Component } from '@angular/core';
import { ModulePages } from '@core/layout';

/** Trang đầu của phân hệ Kho: các trang người dùng mở được. */
@Component({
  selector: 'mep-inventory-home',
  imports: [ModulePages],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h1>Phân hệ Kho</h1>
    <mep-module-pages code="inventory" />
    <p>Chức năng của phân hệ này ở lõi làm từ GĐ 2; màn hình đang được thêm dần.</p>
  `,
})
export class InventoryHome {}
