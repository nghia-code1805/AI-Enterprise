import { ChangeDetectionStrategy, Component } from '@angular/core';

/** Trang giữ chỗ của phân hệ Tài chính: chức năng nghiệp vụ làm từ GĐ 1. */
@Component({
  selector: 'mep-finance-home',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h1>Phân hệ Tài chính</h1>
    <p>Chức năng của phân hệ này làm từ GĐ 1.</p>
  `,
})
export class FinanceHome {}
