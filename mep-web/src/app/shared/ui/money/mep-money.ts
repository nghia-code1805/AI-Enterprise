import { ChangeDetectionStrategy, Component, computed, effect, input } from '@angular/core';
import { DecimalString } from '@shared/decimal/decimal';
import { formatVnd } from '@shared/format';
import { renderFormatted } from '../internal/render-formatted';

/**
 * Ô tiền VND: `<mep-money [value]="'1250000'" />` hiện `1.250.000`. Căn phải, chữ số cùng bề rộng (`tabular-nums`) để
 * cột tiền thẳng hàng; số âm có class `mep-negative` (màu đỏ, và dấu trừ vẫn hiện nên không chỉ dựa vào màu).
 *
 * `value` là chuỗi decimal của API, không bao giờ là `number`. Rỗng, `null`, `undefined` không hiện gì. Chuỗi sai hiện
 * `—` kèm class `mep-invalid` và `title` giải thích, không làm hỏng trang. Thành phần chỉ là chữ: không có `aria`
 * riêng (cell của bảng đã mang vai trò dữ liệu).
 */
@Component({
  selector: 'mep-money',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    class: 'mep-money',
    '[class.mep-negative]': 'view().negative',
    '[class.mep-invalid]': 'view().invalid',
    '[attr.title]': 'view().invalid ? "Giá trị tiền không hợp lệ" : null',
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
export class MepMoney {
  /** Chuỗi decimal của API (`'1250000'`, `'-1250000.5'`). */
  readonly value = input<DecimalString | null | undefined>();

  protected readonly view = computed(() => renderFormatted(this.value(), formatVnd));

  constructor() {
    effect(() => {
      if (this.view().invalid) {
        console.error('mep-money: giá trị không phải số thập phân hợp lệ, hiện "—" thay thế.');
      }
    });
  }
}
