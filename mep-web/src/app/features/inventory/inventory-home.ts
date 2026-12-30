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
  `,
})
export class InventoryHome {}
