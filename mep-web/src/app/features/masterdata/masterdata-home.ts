import { ChangeDetectionStrategy, Component } from '@angular/core';

/** Trang giữ chỗ của phân hệ Danh mục: chức năng nghiệp vụ làm từ GĐ 0. */
@Component({
  selector: 'mep-masterdata-home',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h1>Phân hệ Danh mục</h1>
    <p>Chức năng của phân hệ này làm từ GĐ 0.</p>
  `,
})
export class MasterdataHome {}
