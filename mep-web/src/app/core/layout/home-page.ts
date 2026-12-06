import { ChangeDetectionStrategy, Component } from '@angular/core';

/** Trang chủ trong shell (chưa có nội dung nghiệp vụ). */
@Component({
  selector: 'mep-home-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h1>MEP</h1>
    <p>Chọn một phân hệ ở menu bên trái. Menu chỉ hiện các phân hệ mà bạn được cấp quyền.</p>
  `,
})
export class HomePage {}
