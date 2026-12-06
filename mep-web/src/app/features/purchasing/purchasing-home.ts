import { ChangeDetectionStrategy, Component } from '@angular/core';

/** Trang giữ chỗ của phân hệ Mua hàng: chức năng nghiệp vụ làm từ GĐ 2. */
@Component({
  selector: 'mep-purchasing-home',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h1>Phân hệ Mua hàng</h1>
    <p>Chức năng của phân hệ này làm từ GĐ 2.</p>
  `,
})
export class PurchasingHome {}
