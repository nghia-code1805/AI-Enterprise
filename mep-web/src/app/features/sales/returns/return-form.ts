import { optionsOf } from '@shared/records';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  input,
  output,
  signal,
  untracked,
} from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type {
  SalesInvoiceLineView,
  SalesReturnCreateRequest,
  SalesReturnKind,
  SalesReturnLineView,
  SalesReturnView,
} from '@api/generated';
import { MAX_NUMBER, noLine } from '@core/documents';
import { LinesForm } from '@core/forms';
import { vietnamToday } from '@shared/dates';
import { compare, sum } from '@shared/decimal/decimal';
import { formatQuantity, formatUnitPrice, formatVnd } from '@shared/format';
import { decimalRange, trimmedLength } from '@shared/forms';
import { Lookups } from '@shared/lookups';
import { MepDateInput, MepField, MepLineColumn, MepLineGrid, MepLookup, MepMoney, MepSelect, MepTextInput } from '@ui';
import { map } from 'rxjs';
import { lineAmount } from '../common/amounts';
import { RETURN_KIND } from '../common/names';
import type { ReturnSource } from './return.store';

type LineForm = FormGroup<{
  picked: FormControl<boolean>;
  invoiceLineId: FormControl<string>;
  itemId: FormControl<string>;
  unitPrice: FormControl<string>;
  remainingQuantity: FormControl<string>;
  remainingAmount: FormControl<string>;
  quantity: FormControl<string | null>;
  amount: FormControl<string | null>;
}>;

const picked = (line: FormGroup): boolean => (line as LineForm).controls.picked.value;
const KINDS = optionsOf(RETURN_KIND);

/** Khách trả lại hàng, hoặc giảm giá cho khách, theo đúng một hóa đơn đã phát hành (thiết kế C2 mục 6.3). */
@Component({
  selector: 'mep-return-form',
  imports: [ReactiveFormsModule, MepDateInput, MepField, MepLineGrid, MepLookup, MepMoney, MepSelect, MepTextInput],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <div class="mep-form-grid">
        @if (salesReturn(); as saved) {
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
        @if (isReturn()) {
          <mep-field label="Kho nhận hàng về" required [control]="form.controls.warehouseId">
            <mep-lookup
              [formControl]="form.controls.warehouseId"
              placeholder="Gõ mã hoặc tên kho"
              [search]="lookups.warehouses"
              [resolve]="resolveWarehouse"
            />
          </mep-field>
        }
        <mep-field class="mep-form-wide" label="Lý do" required [control]="form.controls.reason">
          <mep-text-input [formControl]="form.controls.reason" [maxLength]="500" />
        </mep-field>
      </div>
      <h2>{{ isReturn() ? 'Hàng trả lại' : 'Hàng được giảm giá' }}</h2>
      <mep-line-grid
        label="Dòng của hóa đơn"
        [lines]="lines"
        [columns]="columns()"
        [createLine]="noLine"
        [canAdd]="false"
        [canRemove]="false"
      />
      @if (linesError(); as text) {
        <p class="mep-form-error" role="alert">{{ text }}</p>
      }
      <p class="mep-form-total">
        {{ isReturn() ? 'Tiền hàng trả lại, chưa thuế, khoảng:' : 'Cộng tiền giảm, chưa thuế:' }}
        <mep-money [value]="total()" />
      </p>
      <p class="mep-form-hint">
        @if (isReturn()) {
          Số lượng theo đơn vị cơ sở. Số tiền do hệ thống tính từ phần còn lại của hóa đơn lúc lưu. Hàng về kho bằng
          phiếu nhập lập từ chứng từ này sau khi duyệt.
        } @else {
          Giảm giá không đổi số lượng hàng.
        }
        Thuế giá trị gia tăng tính theo thuế suất của hóa đơn gốc.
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
export class ReturnForm extends LinesForm {
  readonly source = input.required<ReturnSource>();
  /** Bản nháp đang sửa; `null` là lập mới. */
  readonly salesReturn = input<SalesReturnView | null>(null);
  readonly submitted = output<SalesReturnCreateRequest>();

  protected readonly lookups = inject(Lookups);
  protected readonly resolveWarehouse = this.lookups.resolve('WAREHOUSE');
  protected readonly noLine = noLine;
  protected readonly kinds = KINDS;
  protected readonly kindNames = RETURN_KIND;
  protected readonly total = signal('0');
  /** Dòng thứ mấy trên màn hình ứng với từng dòng đã gửi. */
  private sent: number[] = [];

  protected readonly lines = new FormArray<LineForm>([]);
  protected readonly form = new FormGroup({
    kind: new FormControl<string | null>('RETURN', Validators.required),
    docDate: new FormControl<string | null>(null, Validators.required),
    warehouseId: new FormControl<string | null>(null, Validators.required),
    reason: new FormControl<string | null>(null, trimmedLength(1, 500)),
    lines: this.lines,
  });
  protected readonly isReturn = toSignal(this.form.controls.kind.valueChanges.pipe(map((kind) => kind === 'RETURN')), {
    initialValue: true,
  });

  protected readonly columns = computed<readonly MepLineColumn[]>(() => [
    { field: 'picked', header: 'Chọn', kind: 'check', width: '4rem' },
    { field: 'itemId', header: 'Mặt hàng', kind: 'ref', refKind: 'ITEM' },
    {
      field: 'unitPrice',
      header: 'Đơn giá',
      kind: 'display',
      numeric: true,
      width: '9rem',
      text: (line) => formatUnitPrice(line['unitPrice'] as string),
    },
    ...(this.isReturn()
      ? [
          {
            field: 'remainingQuantity',
            header: 'Còn trả được',
            kind: 'display',
            numeric: true,
            width: '8rem',
            text: (line: Record<string, unknown>) => formatQuantity(line['remainingQuantity'] as string),
          } as const,
          {
            field: 'quantity',
            header: 'Số trả',
            kind: 'decimal',
            decimal: 'quantity',
            required: true,
            width: '9rem',
            when: picked,
            warning: (line: FormGroup) => over(line, 'quantity', 'remainingQuantity'),
          } as const,
        ]
      : [
          {
            field: 'remainingAmount',
            header: 'Còn giảm được',
            kind: 'display',
            numeric: true,
            width: '10rem',
            text: (line: Record<string, unknown>) => formatVnd(line['remainingAmount'] as string),
          } as const,
          {
            field: 'amount',
            header: 'Tiền giảm, chưa thuế',
            kind: 'decimal',
            decimal: 'money',
            required: true,
            width: '11rem',
            when: picked,
            warning: (line: FormGroup) => over(line, 'amount', 'remainingAmount'),
          } as const,
        ]),
  ]);

  constructor() {
    super();
    this.form.controls.kind.valueChanges.pipe(takeUntilDestroyed()).subscribe(() => this.syncAll());
    this.lines.valueChanges.pipe(takeUntilDestroyed()).subscribe(() => {
      const amounts = this.lines.controls.filter(picked).map((line) => this.amountOf(line));
      this.total.set(sum(amounts.map((amount) => amount ?? '0')));
    });
    effect(() => {
      const source = this.source();
      const salesReturn = this.salesReturn();
      untracked(() => this.fill(source, salesReturn));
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
    const returning = this.returning();
    const { kind, docDate, warehouseId, reason } = this.form.getRawValue();
    this.submitted.emit({
      kind: kind as SalesReturnKind,
      invoiceId: this.source().invoice.id,
      docDate: docDate ?? '',
      warehouseId: returning ? warehouseId : null,
      reason: reason?.trim() ?? '',
      lines: rows.map((row) => {
        const { invoiceLineId, quantity, amount } = this.lines.at(row).getRawValue();
        return { invoiceLineId, quantity: returning ? quantity : null, amount: returning ? null : amount };
      }),
    });
  }

  private returning(): boolean {
    return this.form.controls.kind.value === 'RETURN';
  }

  /** Dòng đã trả hết không hiện, trừ khi bản nháp đang có nó. */
  private fill({ invoice, remaining }: ReturnSource, salesReturn: SalesReturnView | null): void {
    this.lines.clear();
    this.form.reset({
      kind: salesReturn?.kind ?? 'RETURN',
      docDate: salesReturn?.docDate ?? vietnamToday(),
      warehouseId: salesReturn?.warehouseId ?? null,
      reason: salesReturn?.reason ?? null,
    });
    const saved = new Map(salesReturn?.lines.map((line) => [line.invoiceLineId, line]));
    for (const line of invoice.lines) {
      const left = remaining.get(line.id);
      const quantity = left?.remainingQuantity ?? '0';
      const amount = left?.remainingAmount ?? '0';
      if (saved.has(line.id) || compare(quantity, '0') > 0 || compare(amount, '0') > 0) {
        this.lines.push(this.line(line, quantity, amount, saved.get(line.id)));
      }
    }
    this.syncAll();
  }

  private line(
    { id, itemId, unitPrice }: SalesInvoiceLineView,
    remainingQuantity: string,
    remainingAmount: string,
    saved: SalesReturnLineView | undefined,
  ): LineForm {
    const fixed = (value: string) => new FormControl(value, { nonNullable: true });
    const number = (value: string | null | undefined, min: string) =>
      new FormControl(value ?? null, [Validators.required, decimalRange(min, MAX_NUMBER)]);
    const line: LineForm = new FormGroup({
      picked: new FormControl(saved !== undefined, { nonNullable: true }),
      invoiceLineId: fixed(id),
      itemId: fixed(itemId),
      unitPrice: fixed(unitPrice),
      remainingQuantity: fixed(remainingQuantity),
      remainingAmount: fixed(remainingAmount),
      quantity: number(saved === undefined ? remainingQuantity : saved.quantity, '0.0001'),
      amount: number(saved?.quantity === null ? saved.amount : null, '1'),
    });
    line.controls.picked.valueChanges.subscribe(() => this.sync(line));
    return line;
  }

  private syncAll(): void {
    const { warehouseId } = this.form.controls;
    if (this.returning()) {
      warehouseId.enable({ emitEvent: false });
    } else {
      warehouseId.disable({ emitEvent: false });
    }
    this.lines.controls.forEach((line) => this.sync(line));
  }

  /** Chỉ ô của dòng được chọn, và đúng loại, tham gia kiểm tra. */
  private sync({ controls: { picked: check, quantity, amount } }: LineForm): void {
    const returning = this.returning();
    const quiet = { emitEvent: false };
    if (check.value && returning) {
      quantity.enable(quiet);
    } else {
      quantity.disable(quiet);
    }
    if (check.value && !returning) {
      amount.enable(quiet);
    } else {
      amount.disable(quiet);
    }
  }

  private amountOf(line: LineForm): string | null {
    const { quantity, unitPrice, amount } = line.getRawValue();
    return this.returning() ? lineAmount({ quantity, unitPrice }) : lineAmount({ quantity: '1', unitPrice: amount });
  }
}

function over(line: FormGroup, field: 'quantity' | 'amount', limit: 'remainingQuantity' | 'remainingAmount') {
  const value = line.getRawValue() as Record<string, string | null>;
  const typed = value[field] ?? null;
  const left = value[limit] ?? '0';
  return typed !== null && line.controls[field]?.valid === true && compare(typed, left) > 0
    ? 'Vượt phần còn lại của hóa đơn'
    : null;
}
