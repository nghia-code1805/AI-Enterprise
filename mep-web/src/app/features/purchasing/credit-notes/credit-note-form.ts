import { ChangeDetectionStrategy, Component, computed, effect, input, output, signal, untracked } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type {
  SupplierCreditNoteKind,
  SupplierCreditNoteLineView,
  SupplierCreditNoteView,
  SupplierCreditNoteWriteRequest,
  SupplierInvoiceLineView,
} from '@api/generated';
import { LinesForm } from '@core/forms';
import { vietnamToday } from '@shared/dates';
import { compare, isValidDecimal, sum } from '@shared/decimal/decimal';
import { formatQuantity, formatUnitPrice, formatVnd } from '@shared/format';
import { decimalRange, textOrNull, trimmedLength } from '@shared/forms';
import { MepDateInput, MepField, MepLineColumn, MepLineGrid, MepMoney, MepSelect, MepTextInput } from '@ui';
import { map } from 'rxjs';
import { MAX_NUMBER, noLine } from '../common/lines';
import { CREDIT_KIND } from '../common/names';
import { lineAmount } from '../orders/order-amounts';
import type { CreditedInvoice } from './credit-note.store';

type LineForm = FormGroup<{
  picked: FormControl<boolean>;
  supplierInvoiceLineId: FormControl<string>;
  receiptLineId: FormControl<string>;
  itemId: FormControl<string>;
  invoiced: FormControl<string>;
  unitPrice: FormControl<string | null>;
  quantity: FormControl<string | null>;
  amount: FormControl<string | null>;
}>;

const KINDS = [
  { value: 'RETURN', label: 'Trả hàng' },
  { value: 'ALLOWANCE', label: 'Giảm giá, không trả hàng' },
];
const picked = (line: FormGroup): boolean => (line as LineForm).controls.picked.value;

/** Giảm công nợ theo hóa đơn điều chỉnh của nhà cung cấp, cho đúng một hóa đơn hàng hóa đã ghi sổ (ADR 0068). */
@Component({
  selector: 'mep-credit-note-form',
  imports: [ReactiveFormsModule, MepDateInput, MepField, MepLineGrid, MepMoney, MepSelect, MepTextInput],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <div class="mep-form-grid">
        @if (note(); as saved) {
          <div class="mep-form-static">
            <span>Loại</span>
            <strong>{{ kindNames[saved.kind] }}</strong>
          </div>
        } @else {
          <mep-field label="Loại" required [control]="form.controls.kind">
            <mep-select [formControl]="form.controls.kind" [options]="kinds" />
          </mep-field>
        }
        <mep-field label="Ngày chứng từ" required [control]="form.controls.docDate">
          <mep-date-input [formControl]="form.controls.docDate" />
        </mep-field>
        <mep-field label="Ký hiệu hóa đơn điều chỉnh" [control]="form.controls.invoiceSeries">
          <mep-text-input [formControl]="form.controls.invoiceSeries" [maxLength]="20" />
        </mep-field>
        <mep-field label="Số hóa đơn điều chỉnh" required [control]="form.controls.invoiceNo">
          <mep-text-input [formControl]="form.controls.invoiceNo" [maxLength]="50" />
        </mep-field>
        <mep-field label="Ngày hóa đơn điều chỉnh" required [control]="form.controls.invoiceDate">
          <mep-date-input [formControl]="form.controls.invoiceDate" />
        </mep-field>
        <mep-field class="mep-form-wide" label="Diễn giải" required [control]="form.controls.description">
          <mep-text-input [formControl]="form.controls.description" [maxLength]="1000" />
        </mep-field>
      </div>
      <h2>{{ isReturn() ? 'Hàng trả lại' : 'Hàng được giảm giá' }}</h2>
      <mep-line-grid
        label="Dòng của hóa đơn gốc"
        [lines]="lines"
        [columns]="columns()"
        [createLine]="noLine"
        [canAdd]="false"
        [canRemove]="false"
      />
      @if (linesError(); as text) {
        <p class="mep-form-error" role="alert">{{ text }}</p>
      }
      <p class="mep-form-total">Cộng tiền giảm, chưa thuế: <mep-money [value]="total()" /></p>
      <p class="mep-form-hint">
        @if (isReturn()) {
          Số lượng theo đơn vị cơ sở. Để trống số tiền thì tính theo đơn giá của hóa đơn gốc. Hàng rời kho bằng phiếu
          xuất trả riêng, lập trước hay sau đều được.
        } @else {
          Giảm giá không đổi số lượng hàng trong kho.
        }
        Thuế giá trị gia tăng tính theo thuế suất của hóa đơn gốc lúc lưu.
      </p>
      <div class="mep-form-actions">
        <button type="submit" class="mep-button" [disabled]="busy()">{{ busy() ? 'Đang lưu…' : 'Lưu nháp' }}</button>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="busy()" (click)="cancelled.emit()">
          Hủy bỏ
        </button>
      </div>
    </form>
  `,
})
export class CreditNoteForm extends LinesForm {
  readonly source = input.required<CreditedInvoice>();
  /** Bản nháp đang sửa; `null` là lập mới. */
  readonly note = input<SupplierCreditNoteView | null>(null);
  readonly submitted = output<SupplierCreditNoteWriteRequest>();

  protected readonly noLine = noLine;
  protected readonly kinds = KINDS;
  protected readonly kindNames = CREDIT_KIND;
  protected readonly total = signal('0');
  /** Dòng thứ mấy trên màn hình ứng với từng dòng đã gửi. */
  private sent: number[] = [];

  protected readonly lines = new FormArray<LineForm>([]);
  protected readonly form = new FormGroup({
    kind: new FormControl<string | null>('RETURN', Validators.required),
    docDate: new FormControl<string | null>(null, Validators.required),
    invoiceSeries: new FormControl<string | null>(null, trimmedLength(0, 20)),
    invoiceNo: new FormControl<string | null>(null, trimmedLength(1, 50)),
    invoiceDate: new FormControl<string | null>(null, Validators.required),
    description: new FormControl<string | null>(null, trimmedLength(1, 1000)),
    lines: this.lines,
  });
  protected readonly isReturn = toSignal(this.form.controls.kind.valueChanges.pipe(map((kind) => kind === 'RETURN')), {
    initialValue: true,
  });

  protected readonly columns = computed<readonly MepLineColumn[]>(() => [
    { field: 'picked', header: 'Chọn', kind: 'check', width: '4rem' },
    { field: 'itemId', header: 'Mặt hàng', kind: 'ref', refKind: 'ITEM' },
    {
      field: 'invoiced',
      header: 'Trên hóa đơn',
      kind: 'display',
      numeric: true,
      width: '8rem',
      text: (line) => formatQuantity(line['invoiced'] as string),
    },
    {
      field: 'unitPrice',
      header: 'Đơn giá',
      kind: 'display',
      numeric: true,
      width: '8rem',
      text: (line) => (typeof line['unitPrice'] === 'string' ? formatUnitPrice(line['unitPrice']) : '—'),
    },
    ...(this.isReturn()
      ? [
          {
            field: 'quantity',
            header: 'Số trả',
            kind: 'decimal',
            decimal: 'quantity',
            required: true,
            width: '9rem',
            when: picked,
            warning: (line: FormGroup) => this.awaitingNote(line as LineForm),
          } as const,
        ]
      : []),
    {
      field: 'amount',
      header: 'Tiền giảm, chưa thuế',
      kind: 'decimal',
      decimal: 'money',
      required: !this.isReturn(),
      width: '11rem',
      when: picked,
      warning: (line) => this.computedNote(line as LineForm),
    },
  ]);

  constructor() {
    super();
    this.form.controls.kind.valueChanges
      .pipe(takeUntilDestroyed())
      .subscribe(() => this.lines.controls.forEach((line) => this.sync(line)));
    this.lines.valueChanges.pipe(takeUntilDestroyed()).subscribe(() => {
      const chosen = this.lines.controls.filter(picked);
      this.total.set(sum(chosen.map((line) => this.amountOf(line) ?? '0')));
    });
    effect(() => {
      const source = this.source();
      const note = this.note();
      untracked(() => this.fill(source, note));
    });
  }

  protected isBlank(): boolean {
    return false;
  }

  protected override fieldOf(field: string): string {
    return field.replace(/^lines\[(\d+)\]/, (whole, index: string) => {
      const row = this.sent.find((_row, position) => String(position) === index);
      return row === undefined ? whole : `lines[${String(row)}]`;
    });
  }

  protected submit(): void {
    const rows = this.lines.controls.flatMap((line, index) => (picked(line) ? [index] : []));
    const complete = this.complete();
    if (rows.length === 0) {
      this.linesError.set('Chọn ít nhất một dòng của hóa đơn.');
      return;
    }
    if (!complete) {
      return;
    }
    this.sent = rows;
    const value = this.form.getRawValue();
    this.submitted.emit({
      kind: value.kind as SupplierCreditNoteKind,
      supplierInvoiceId: this.source().id,
      docDate: value.docDate ?? '',
      invoiceSeries: textOrNull(value.invoiceSeries),
      invoiceNo: value.invoiceNo?.trim() ?? '',
      invoiceDate: value.invoiceDate ?? '',
      description: value.description?.trim() ?? '',
      lines: rows.map((row) => {
        const { supplierInvoiceLineId, quantity, amount } = this.lines.at(row).getRawValue();
        return { supplierInvoiceLineId, quantity: this.returning() ? quantity : null, amount };
      }),
    });
  }

  private returning(): boolean {
    return this.form.controls.kind.value === 'RETURN';
  }

  private fill({ invoice, awaiting }: CreditedInvoice, note: SupplierCreditNoteView | null): void {
    const today = vietnamToday();
    this.lines.clear();
    this.form.reset({
      kind: note?.kind ?? 'RETURN',
      docDate: note?.docDate ?? today,
      invoiceSeries: note?.invoiceSeries ?? null,
      invoiceNo: note?.invoiceNo ?? null,
      invoiceDate: note?.invoiceDate ?? today,
      description: note?.description ?? null,
    });
    const saved = new Map(note?.lines.map((line) => [line.supplierInvoiceLineId, line]));
    for (const line of invoice.lines) {
      this.lines.push(this.line(line, awaiting.get(line.receiptLineId), note === null ? null : saved.get(line.id)));
    }
  }

  /** Lập mới thì tích sẵn dòng đang chờ hóa đơn điều chỉnh, với đúng số đang chờ; sửa thì theo dòng đã lưu. */
  private line(
    source: SupplierInvoiceLineView,
    awaiting: string | undefined,
    saved: SupplierCreditNoteLineView | null | undefined,
  ): LineForm {
    // Một lần nhận có thể nằm trên nhiều hóa đơn: số gợi ý không vượt số của dòng hóa đơn này.
    const suggested =
      awaiting !== undefined && compare(awaiting, source.quantity) > 0 ? source.quantity : (awaiting ?? null);
    const quantity = saved === null ? suggested : (saved?.quantity ?? null);
    const byPrice = lineAmount({ quantity, unitPrice: source.unitPrice });
    const amount = saved?.amount ?? null;
    const line: LineForm = new FormGroup({
      picked: new FormControl(saved === null ? suggested !== null : saved !== undefined, { nonNullable: true }),
      supplierInvoiceLineId: new FormControl(source.id, { nonNullable: true }),
      receiptLineId: new FormControl(source.receiptLineId, { nonNullable: true }),
      itemId: new FormControl(source.itemId, { nonNullable: true }),
      invoiced: new FormControl(source.quantity, { nonNullable: true }),
      unitPrice: new FormControl(source.unitPrice),
      quantity: new FormControl(quantity, [Validators.required, decimalRange('0.0001', MAX_NUMBER)]),
      // Tiền trùng đơn giá hóa đơn là số lõi tự tính: để trống lại, sửa số lượng thì tiền theo.
      amount: new FormControl(
        amount !== null && byPrice !== null && compare(amount, byPrice) === 0 ? null : amount,
        decimalRange('1', MAX_NUMBER),
      ),
    });
    this.sync(line);
    line.controls.picked.valueChanges.subscribe(() => this.sync(line));
    return line;
  }

  /** Chỉ ô của dòng được chọn, và đúng loại, tham gia kiểm tra. Giảm giá thì bắt buộc có số tiền. */
  private sync({ controls: { picked: check, quantity, amount } }: LineForm): void {
    const returning = this.returning();
    const quiet = { emitEvent: false };
    amount.setValidators([...(returning ? [] : [Validators.required]), decimalRange('1', MAX_NUMBER)]);
    if (check.value) {
      amount.enable(quiet);
    } else {
      amount.disable(quiet);
    }
    if (check.value && returning) {
      quantity.enable(quiet);
    } else {
      quantity.disable(quiet);
    }
  }

  private amountOf(line: LineForm): string | null {
    const { quantity, unitPrice, amount } = line.getRawValue();
    if (amount !== null && amount !== '') {
      return isValidDecimal(amount) ? amount : null;
    }
    return this.returning() ? lineAmount({ quantity, unitPrice }) : null;
  }

  private awaitingNote({ controls: { receiptLineId, quantity } }: LineForm): string | null {
    const awaiting = this.source().awaiting.get(receiptLineId.value);
    if (awaiting === undefined) {
      return 'Chưa có phiếu xuất trả cho lần nhận này';
    }
    return quantity.value !== null && compare(quantity.value, awaiting) !== 0
      ? `Đã trả, chờ điều chỉnh: ${formatQuantity(awaiting)}`
      : null;
  }

  private computedNote(line: LineForm): string | null {
    const amount = this.returning() && !line.controls.amount.value ? this.amountOf(line) : null;
    return amount === null ? null : `Theo đơn giá: ${formatVnd(amount)}`;
  }
}
