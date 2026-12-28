import { ChangeDetectionStrategy, Component } from '@angular/core';
import { ModulePages } from '@core/layout';

/** Trang đầu của phân hệ Danh mục: các trang người dùng mở được. */
@Component({
  selector: 'mep-masterdata-home',
  imports: [ModulePages],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h1>Phân hệ Danh mục</h1>
    <mep-module-pages code="masterdata" />
    <p>Chức năng của phân hệ này ở lõi làm từ GĐ 0; màn hình đang được thêm dần.</p>
  `,
})
export class MasterdataHome {}
