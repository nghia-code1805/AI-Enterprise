import { ChangeDetectionStrategy, Component } from '@angular/core';
import { ModulePages } from '@core/layout';

/** Trang đầu của phân hệ Tài chính: các trang người dùng mở được. */
@Component({
  selector: 'mep-finance-home',
  imports: [ModulePages],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h1>Phân hệ Tài chính</h1>
    <mep-module-pages code="finance" />
    <p>Chức năng của phân hệ này ở lõi làm từ GĐ 1; màn hình đang được thêm dần.</p>
  `,
})
export class FinanceHome {}
