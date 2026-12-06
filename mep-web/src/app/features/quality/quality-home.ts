import { ChangeDetectionStrategy, Component } from '@angular/core';

/** Trang giữ chỗ của phân hệ Chất lượng: chức năng nghiệp vụ làm từ GĐ 3. */
@Component({
  selector: 'mep-quality-home',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h1>Phân hệ Chất lượng</h1>
    <p>Chức năng của phân hệ này làm từ GĐ 3.</p>
  `,
})
export class QualityHome {}
