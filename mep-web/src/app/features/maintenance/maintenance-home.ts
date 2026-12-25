import { ChangeDetectionStrategy, Component } from '@angular/core';

/** Trang giữ chỗ của phân hệ Bảo trì: chức năng nghiệp vụ làm từ GĐ 5. */
@Component({
  selector: 'mep-maintenance-home',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h1>Phân hệ Bảo trì</h1>
    <p>Chức năng của phân hệ này làm từ GĐ 5.</p>
  `,
})
export class MaintenanceHome {}
