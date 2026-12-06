import { ChangeDetectionStrategy, Component } from '@angular/core';

/** Trang giữ chỗ của phân hệ Kho: chức năng nghiệp vụ làm từ GĐ 2. */
@Component({
  selector: 'mep-inventory-home',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h1>Phân hệ Kho</h1>
    <p>Chức năng của phân hệ này làm từ GĐ 2.</p>
  `,
})
export class InventoryHome {}
