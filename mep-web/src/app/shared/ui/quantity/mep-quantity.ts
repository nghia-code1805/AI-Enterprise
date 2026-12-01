import { ChangeDetectionStrategy, Component, computed, effect, input } from '@angular/core';
import { DecimalString } from '@shared/decimal/decimal';
import { formatQuantity } from '@shared/format';
import { renderFormatted } from '../internal/render-formatted';

/**
 * Ô số lượng: tối đa 4 số lẻ, bỏ số 0 thừa (`'12.5000'` hiện `12,5`), làm tròn `HALF_UP`. Cùng quy ước với
 * `mep-money` về căn phải, số âm (`mep-negative`), giá trị rỗng và chuỗi sai (`—`, `mep-invalid`).
 */
@Component({
  selector: 'mep-quantity',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    class: 'mep-quantity',
    '[class.mep-negative]': 'view().negative',
    '[class.mep-invalid]': 'view().invalid',
    '[attr.title]': 'view().invalid ? "Số lượng không hợp lệ" : null',
  },
  template: `{{ view().text }}`,
  styles: `
    :host {
      display: block;
      text-align: right;
      font-variant-numeric: tabular-nums;
    }
    :host(.mep-negative) {
      color: var(--p-red-600, #dc2626);
    }
    :host(.mep-invalid) {
      color: var(--p-text-muted-color, #64748b);
    }
  `,
})
export class MepQuantity {
  /** Chuỗi decimal của API (`'12.5000'`). */
  readonly value = input<DecimalString | null | undefined>();

  protected readonly view = computed(() => renderFormatted(this.value(), formatQuantity));

  constructor() {
    effect(() => {
      if (this.view().invalid) {
        console.error('mep-quantity: giá trị không phải số thập phân hợp lệ, hiện "—" thay thế.');
      }
    });
  }
}
