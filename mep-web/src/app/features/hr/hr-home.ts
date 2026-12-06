import { ChangeDetectionStrategy, Component } from '@angular/core';

/** Trang giữ chỗ của phân hệ Nhân sự: chức năng nghiệp vụ làm từ GĐ 4. */
@Component({
  selector: 'mep-hr-home',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h1>Phân hệ Nhân sự</h1>
    <p>Chức năng của phân hệ này làm từ GĐ 4.</p>
  `,
})
export class HrHome {}
