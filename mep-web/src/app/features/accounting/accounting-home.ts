import { ChangeDetectionStrategy, Component } from '@angular/core';
import { ModulePages } from '@core/layout';

/** Trang đầu của phân hệ Kế toán: các trang người dùng mở được. */
@Component({
  selector: 'mep-accounting-home',
  imports: [ModulePages],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h1>Phân hệ Kế toán</h1>
    <mep-module-pages code="accounting" />
  `,
})
export class AccountingHome {}
