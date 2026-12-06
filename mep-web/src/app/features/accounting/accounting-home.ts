import { ChangeDetectionStrategy, Component } from '@angular/core';

/** Trang giữ chỗ của phân hệ Kế toán: chức năng nghiệp vụ làm từ GĐ 1. */
@Component({
  selector: 'mep-accounting-home',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h1>Phân hệ Kế toán</h1>
    <p>Chức năng của phân hệ này làm từ GĐ 1.</p>
  `,
})
export class AccountingHome {}
