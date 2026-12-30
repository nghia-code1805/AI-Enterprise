import { ChangeDetectionStrategy, Component, computed, effect, input, output, untracked } from '@angular/core';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import type { RfqQuoteRequest, RfqView } from '@api/generated';
import { MAX_NUMBER, noLine } from '@core/documents';
import { LinesForm } from '@core/forms';
import { formatQuantity, formatVnd } from '@shared/format';
import { decimalRange, textOrNull, trimmedLength } from '@shared/forms';
import { MepField, MepLineColumn, MepLineGrid, MepRef, MepTextInput } from '@ui';
import { lineAmount } from '../orders/order-amounts';

const COLUMNS: readonly MepLineColumn[] = [
  { field: 'itemId', header: 'Mặt hàng', kind: 'ref', refKind: 'ITEM' },
  { field: 'uomId', header: 'ĐVT', kind: 'ref', refKind: 'UOM', show: 'name', width: '6rem' },
  {
    field: 'quantity',
    header: 'Số lượng',
    kind: 'display',
    numeric: true,
    width: '8rem',
    text: (line) => formatQuantity(line['quantity'] as string),
  },
  { field: 'unitPrice', header: 'Đơn giá, chưa thuế', kind: 'decimal', decimal: 'unitPrice', width: '11rem' },
  {
    field: 'amount',
    header: 'Tiền hàng',
    kind: 'display',
    numeric: true,
    width: '9rem',
    text: (line) => {
      const amount = lineAmount(line);
      return amount === null ? '—' : formatVnd(amount);
    },
  },
];

/** Ghi báo giá của một nhà cung cấp; dòng để trống là nơi đó không báo. */
@Component({
  selector: 'mep-rfq-quote-form',
  imports: [ReactiveFormsModule, MepField, MepLineGrid, MepRef, MepTextInput],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2>Báo giá của <mep-ref kind="SUPPLIER" [id]="supplierId()" /></h2>
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <mep-line-grid
        label="Đơn giá từng dòng"
        [lines]="lines"
        [columns]="columns"
        [createLine]="noLine"
        [canAdd]="false"
        [canRemove]="false"
      />
      <p class="mep-form-hint">Dòng nào nơi này không báo thì để trống. Báo đủ mọi dòng mới chọn được.</p>
      <div class="mep-form-grid">
        <mep-field class="mep-form-wide" label="Ghi chú" [control]="form.controls.note">
          <mep-text-input formControlName="note" [maxLength]="500" />
        </mep-field>
      </div>
      <div class="mep-form-actions">
        <button type="submit" class="mep-button" [disabled]="busy()">{{ busy() ? 'Đang lưu…' : 'Lưu báo giá' }}</button>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="busy()" (click)="cancelled.emit()">
          Hủy bỏ
        </button>
      </div>
    </form>
  `,
})
export class RfqQuoteForm extends LinesForm {
  readonly rfq = input.required<RfqView>();
  readonly supplierId = input.required<string>();
  readonly submitted = output<RfqQuoteRequest>();

  protected readonly columns = COLUMNS;
  protected readonly noLine = noLine;
  protected readonly lines = new FormArray<FormGroup>([]);
  protected readonly form = new FormGroup({
    note: new FormControl<string | null>(null, trimmedLength(0, 500)),
    lines: this.lines,
  });
  private readonly current = computed(() =>
    this.rfq().suppliers.find(({ supplierId }) => supplierId === this.supplierId()),
  );

  constructor() {
    super();
    effect(() => {
      const { lines } = this.rfq();
      const current = this.current();
      untracked(() => {
        const prices = new Map(current?.quotes.map(({ rfqLineId, unitPrice }) => [rfqLineId, unitPrice]));
        this.lines.clear();
        this.form.reset({ note: current?.note ?? null });
        for (const { id, itemId, uomId, quantity } of lines) {
          this.lines.push(
            new FormGroup({
              rfqLineId: new FormControl(id),
              itemId: new FormControl(itemId),
              uomId: new FormControl(uomId),
              quantity: new FormControl(quantity),
              unitPrice: new FormControl(prices.get(id) ?? null, decimalRange('0.0001', MAX_NUMBER)),
            }),
          );
        }
      });
    });
  }

  protected isBlank(): boolean {
    return false;
  }

  protected submit(): void {
    if (!this.complete()) {
      return;
    }
    const { note, lines } = this.form.getRawValue();
    const prices = lines as { rfqLineId: string; unitPrice: string | null }[];
    this.submitted.emit({
      note: textOrNull(note),
      lines: prices.flatMap(({ rfqLineId, unitPrice }) => (unitPrice === null ? [] : [{ rfqLineId, unitPrice }])),
    });
  }
}
