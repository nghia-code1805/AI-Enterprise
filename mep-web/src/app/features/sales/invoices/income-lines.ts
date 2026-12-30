import { ChangeDetectionStrategy, Component, DestroyRef, inject, input, OnInit, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { SalesInvoiceIncomeLineRequest, SalesInvoiceIncomeLineView, VatCategory } from '@api/generated';
import { MAX_NUMBER } from '@core/documents';
import { decimalRange, trimmedLength } from '@shared/forms';
import { formatVnd } from '@shared/format';
import { Lookups } from '@shared/lookups';
import { MepDecimalInput, MepField, MepLookup, MepSelect, MepTextInput } from '@ui';
import { startWith } from 'rxjs';
import { lineAmount } from '../common/amounts';
import { VAT_OPTIONS } from '../common/names';

type Field = 'description' | 'unit' | 'quantity' | 'unitPrice' | 'vatCategory' | 'accountCode';
export type IncomeLineForm = FormGroup<Record<Field, FormControl<string | null>>>;

/** Một dòng ghi tay của hóa đơn thu nhập khác. */
export const incomeLine = (line?: SalesInvoiceIncomeLineView): IncomeLineForm =>
  new FormGroup({
    description: new FormControl(line?.description ?? null, trimmedLength(1, 500)),
    unit: new FormControl(line?.unit ?? null, trimmedLength(1, 50)),
    quantity: new FormControl(line?.quantity ?? '1', [Validators.required, decimalRange('0.0001', MAX_NUMBER)]),
    unitPrice: new FormControl(line?.unitPrice ?? null, [Validators.required, decimalRange('0', MAX_NUMBER)]),
    vatCategory: new FormControl<string | null>(line?.vatCategory ?? 'STANDARD', Validators.required),
    accountCode: new FormControl(line?.accountCode ?? '711', Validators.required),
  });

export const isBlankIncome = ({ value }: IncomeLineForm): boolean =>
  !value.description?.trim() && !value.unit?.trim() && !value.unitPrice;

export function incomeRequest(line: IncomeLineForm): SalesInvoiceIncomeLineRequest {
  const { description, unit, quantity, unitPrice, vatCategory, accountCode } = line.getRawValue();
  return {
    description: description?.trim() ?? '',
    unit: unit?.trim() ?? '',
    quantity: quantity ?? '',
    unitPrice: unitPrice ?? '',
    vatCategory: vatCategory as VatCategory,
    accountCode,
  };
}

/** Các khoản thu ghi tay: mỗi khoản một khối ô vì có sáu ô nhập. */
@Component({
  selector: 'mep-income-lines',
  imports: [ReactiveFormsModule, MepDecimalInput, MepField, MepLookup, MepSelect, MepTextInput],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @for (row of rows(); track row) {
      <fieldset class="mep-form-block">
        <legend>Khoản thu {{ $index + 1 }}</legend>
        <div class="mep-form-grid">
          <mep-field class="mep-form-wide" label="Nội dung" required [control]="row.controls.description">
            <mep-text-input [formControl]="row.controls.description" [maxLength]="500" />
          </mep-field>
          <mep-field label="Đơn vị tính" required [control]="row.controls.unit">
            <mep-text-input [formControl]="row.controls.unit" [maxLength]="50" />
          </mep-field>
          <mep-field label="Số lượng" required [control]="row.controls.quantity">
            <mep-decimal-input [formControl]="row.controls.quantity" kind="quantity" />
          </mep-field>
          <mep-field label="Đơn giá, chưa thuế" required [control]="row.controls.unitPrice" [hint]="amountText(row)">
            <mep-decimal-input [formControl]="row.controls.unitPrice" kind="unitPrice" />
          </mep-field>
          <mep-field label="Thuế" required [control]="row.controls.vatCategory">
            <mep-select [formControl]="row.controls.vatCategory" [options]="vatOptions" />
          </mep-field>
          <mep-field label="Tài khoản thu nhập" required [control]="row.controls.accountCode">
            <mep-lookup
              [formControl]="row.controls.accountCode"
              placeholder="711 hoặc tài khoản chi tiết"
              [search]="accounts"
              [resolve]="lookups.resolveAccount"
            />
          </mep-field>
        </div>
        @if (rows().length > 1) {
          <button type="button" class="mep-link-button" (click)="remove($index)">Bỏ khoản này</button>
        }
      </fieldset>
    }
    <button type="button" class="mep-link-button" (click)="add()">+ Thêm khoản thu</button>
  `,
})
export class IncomeLinesEditor implements OnInit {
  readonly lines = input.required<FormArray<IncomeLineForm>>();

  protected readonly lookups = inject(Lookups);
  private readonly destroyRef = inject(DestroyRef);
  protected readonly accounts = this.lookups.accounts('711');
  protected readonly vatOptions = VAT_OPTIONS;
  /** Các dòng để vẽ; mảng mới mỗi khi một dòng đổi. */
  protected readonly rows = signal<readonly IncomeLineForm[]>([]);

  ngOnInit(): void {
    const lines = this.lines();
    lines.valueChanges
      .pipe(startWith(null), takeUntilDestroyed(this.destroyRef))
      .subscribe(() => this.rows.set([...lines.controls]));
  }

  protected amountText({ value }: IncomeLineForm): string {
    const amount = lineAmount(value);
    return amount === null ? '' : `Thành tiền ${formatVnd(amount)}`;
  }

  protected add(): void {
    this.lines().push(incomeLine());
    this.lines().markAsDirty();
  }

  protected remove(index: number): void {
    this.lines().removeAt(index);
    this.lines().markAsDirty();
  }
}
