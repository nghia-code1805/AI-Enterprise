import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { MepMoney } from '@ui';

/** Ba số cuối của một chứng từ bán: tiền hàng, thuế, tổng cộng; do lõi tính. */
@Component({
  selector: 'mep-sales-totals',
  imports: [MepMoney],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <dl class="mep-totals">
      <div>
        <dt>Tiền hàng</dt>
        <dd><mep-money [value]="of().amount" /></dd>
      </div>
      <div>
        <dt>Thuế giá trị gia tăng</dt>
        <dd><mep-money [value]="of().vatAmount" /></dd>
      </div>
      <div>
        <dt>Tổng cộng</dt>
        <dd data-testid="total"><mep-money [value]="of().totalAmount" /></dd>
      </div>
    </dl>
  `,
})
export class SalesTotals {
  readonly of = input.required<{ amount: string; vatAmount: string; totalAmount: string }>();
}
