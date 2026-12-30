import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import type { RfqView } from '@api/generated';
import { formatUnitPrice } from '@shared/format';
import { MepMoney, MepQuantity, MepRef, MepTag } from '@ui';
import { comparePrices, lowestTotals } from './rfq-comparison';

/** Bảng so sánh báo giá: mỗi nhà cung cấp một cột, giá thấp nhất từng dòng có nhãn, dòng cuối là tổng trước thuế. */
@Component({
  selector: 'mep-rfq-price-table',
  imports: [MepMoney, MepQuantity, MepRef, MepTag],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="mep-rfq-scroll" role="region" aria-label="Bảng so sánh báo giá" tabindex="0">
      <table>
        <thead>
          <tr>
            <th scope="col">Mặt hàng</th>
            <th scope="col">ĐVT</th>
            <th scope="col" class="mep-rfq-number">Số lượng</th>
            @for (supplier of rfq().suppliers; track supplier.supplierId) {
              <th scope="col" class="mep-rfq-number">
                <mep-ref kind="SUPPLIER" [id]="supplier.supplierId" />
                @if (supplier.supplierId === rfq().selectedSupplierId) {
                  <mep-tag label="Được chọn" tone="good" />
                }
                @if (canQuote()) {
                  <button type="button" class="mep-link-button" (click)="quote.emit(supplier.supplierId)">
                    {{ supplier.quotes.length === 0 ? 'Ghi giá' : 'Sửa giá' }}
                  </button>
                }
              </th>
            }
          </tr>
        </thead>
        <tbody>
          @for (line of lines(); track line.id) {
            <tr>
              <th scope="row"><mep-ref kind="ITEM" [id]="line.itemId" /></th>
              <td><mep-ref kind="UOM" [id]="line.uomId" show="name" /></td>
              <td class="mep-rfq-number"><mep-quantity [value]="line.quantity" /></td>
              @for (price of line.prices; track price.supplierId) {
                <td class="mep-rfq-number">
                  {{ price.unitPrice === null ? '—' : format(price.unitPrice) }}
                  @if (price.lowest) {
                    <mep-tag label="Thấp nhất" tone="good" />
                  }
                </td>
              }
            </tr>
          }
        </tbody>
        <tfoot>
          <tr>
            <th scope="row" colspan="3">Tổng trước thuế</th>
            @for (supplier of rfq().suppliers; track supplier.supplierId) {
              <td class="mep-rfq-number">
                @if (supplier.amount !== null) {
                  <mep-money [value]="supplier.amount" />
                  @if (lowest().has(supplier.supplierId)) {
                    <mep-tag label="Thấp nhất" tone="good" />
                  }
                } @else {
                  {{ supplier.complete ? 'Đã báo đủ' : supplier.quotes.length === 0 ? 'Chưa báo' : 'Báo thiếu dòng' }}
                }
              </td>
            }
          </tr>
          @if (hasNotes()) {
            <tr>
              <th scope="row" colspan="3">Ghi chú</th>
              @for (supplier of rfq().suppliers; track supplier.supplierId) {
                <td class="mep-rfq-note">{{ supplier.note ?? '' }}</td>
              }
            </tr>
          }
        </tfoot>
      </table>
    </div>
  `,
  styles: `
    .mep-rfq-scroll {
      overflow-x: auto;
    }
    table {
      border-collapse: collapse;
      min-width: 100%;
    }
    th,
    td {
      padding: 0.5rem 0.75rem;
      border-bottom: 1px solid var(--p-content-border-color, #e2e8f0);
      text-align: left;
      vertical-align: top;
    }
    tbody th {
      font-weight: 400;
    }
    tfoot tr:first-child {
      font-weight: 600;
    }
    .mep-rfq-number {
      min-width: 8rem;
      text-align: right;
      font-variant-numeric: tabular-nums;
    }
    .mep-rfq-number mep-tag,
    .mep-rfq-number button {
      display: block;
      margin-left: auto;
    }
    .mep-rfq-note {
      max-width: 14rem;
      font-weight: 400;
      overflow-wrap: anywhere;
    }
  `,
})
export class RfqPriceTable {
  readonly rfq = input.required<RfqView>();
  readonly canQuote = input(false);
  /** Mở form ghi giá của nhà cung cấp này. */
  readonly quote = output<string>();

  protected readonly format = formatUnitPrice;
  protected readonly lines = computed(() => comparePrices(this.rfq()));
  protected readonly lowest = computed(() => lowestTotals(this.rfq().suppliers));
  protected readonly hasNotes = computed(() => this.rfq().suppliers.some(({ note }) => note !== null));
}
