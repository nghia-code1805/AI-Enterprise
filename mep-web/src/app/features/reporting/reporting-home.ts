import { ChangeDetectionStrategy, Component } from '@angular/core';

/** Trang giữ chỗ của phân hệ Báo cáo: chức năng nghiệp vụ làm từ GĐ 5. */
@Component({
  selector: 'mep-reporting-home',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h1>Phân hệ Báo cáo</h1>
    <p>Chức năng của phân hệ này làm từ GĐ 5.</p>
  `,
})
export class ReportingHome {}
