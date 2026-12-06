import { ChangeDetectionStrategy, Component } from '@angular/core';

/** Trang giữ chỗ của phân hệ Quản trị hệ thống: chức năng nghiệp vụ làm từ GĐ 0. */
@Component({
  selector: 'mep-platform-home',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h1>Phân hệ Quản trị hệ thống</h1>
    <p>Chức năng của phân hệ này làm từ GĐ 0.</p>
  `,
})
export class PlatformHome {}
