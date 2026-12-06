import { ChangeDetectionStrategy, Component } from '@angular/core';

/** Trang giữ chỗ của phân hệ Sản xuất: chức năng nghiệp vụ làm từ GĐ 3. */
@Component({
  selector: 'mep-manufacturing-home',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h1>Phân hệ Sản xuất</h1>
    <p>Chức năng của phân hệ này làm từ GĐ 3.</p>
  `,
})
export class ManufacturingHome {}
