import { ChangeDetectionStrategy, Component, effect, numberAttribute, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { SupplierInvoiceAssetLineView, SupplierInvoiceView, VatCategory } from '@api/generated';
import { MAX_NUMBER } from '@core/documents';
import { vietnamToday } from '@shared/dates';
import { isValidDecimal, sum } from '@shared/decimal/decimal';
import { decimalRange, trimmedLength } from '@shared/forms';
import { MepDateInput, MepDecimalInput, MepField, MepLookup, MepMoney, MepSelect, MepTextInput } from '@ui';
import { VAT_OPTIONS } from '../common/names';
import { headerControls, InvoiceEntry, InvoiceHeader } from './invoice-entry';

type LineForm = FormGroup<
  Record<
    | 'assetName'
    | 'assetOrgUnitId'
    | 'assetAccount'
    | 'accumulatedAccount'
    | 'expenseAccount'
    | 'usefulLifeMonths'
    | 'inServiceDate'
    | 'amount'
    | 'vatCategory',
    FormControl<string | null>
  >
>;

/** Lõi nhận tối đa 1.200 tháng sử dụng. */
const MAX_MONTHS = '1200';

/** Hóa đơn mua tài sản cố định: mỗi tài sản một khối, ghi sổ xong thì thành một thẻ tài sản. */
@Component({
  selector: 'mep-asset-invoice-form',
  imports: [
    ReactiveFormsModule,
    InvoiceHeader,
    MepDateInput,
    MepDecimalInput,
    MepField,
    MepLookup,
    MepMoney,
    MepSelect,
    MepTextInput,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <mep-invoice-header [controls]="form.controls" />
      <h2>Tài sản</h2>
      @for (asset of assets(); track asset) {
        <fieldset class="mep-form-block">
          <legend>Tài sản {{ $index + 1 }}</legend>
          <div class="mep-form-grid">
            <mep-field class="mep-form-wide" label="Tên tài sản" required [control]="asset.controls.assetName">
              <mep-text-input [formControl]="asset.controls.assetName" [maxLength]="200" />
            </mep-field>
            <mep-field label="Bộ phận sử dụng" required [control]="asset.controls.assetOrgUnitId">
              <mep-lookup
                [formControl]="asset.controls.assetOrgUnitId"
                placeholder="Gõ mã hoặc tên đơn vị"
                [search]="lookups.orgUnits"
                [resolve]="resolveOrgUnit"
              />
            </mep-field>
            <mep-field label="Nguyên giá, chưa thuế" required [control]="asset.controls.amount">
              <mep-decimal-input [formControl]="asset.controls.amount" kind="money" />
            </mep-field>
            <mep-field label="Thuế" required [control]="asset.controls.vatCategory">
              <mep-select [formControl]="asset.controls.vatCategory" [options]="vatOptions" />
            </mep-field>
            <mep-field label="Ngày đưa vào sử dụng" required [control]="asset.controls.inServiceDate">
              <mep-date-input [formControl]="asset.controls.inServiceDate" />
            </mep-field>
            <mep-field label="Số tháng sử dụng" required [control]="asset.controls.usefulLifeMonths">
              <mep-decimal-input [formControl]="asset.controls.usefulLifeMonths" kind="integer" />
            </mep-field>
            <mep-field label="Tài khoản nguyên giá" required [control]="asset.controls.assetAccount">
              <mep-lookup
                [formControl]="asset.controls.assetAccount"
                placeholder="211 hoặc 213"
                [search]="assetAccounts"
                [resolve]="lookups.resolveAccount"
              />
            </mep-field>
            <mep-field label="Tài khoản hao mòn" required [control]="asset.controls.accumulatedAccount">
              <mep-lookup
                [formControl]="asset.controls.accumulatedAccount"
                placeholder="214"
                [search]="accumulatedAccounts"
                [resolve]="lookups.resolveAccount"
              />
            </mep-field>
            <mep-field label="Tài khoản chi phí khấu hao" required [control]="asset.controls.expenseAccount">
              <mep-lookup
                [formControl]="asset.controls.expenseAccount"
                placeholder="627, 641 hoặc 642"
                [search]="expenseAccounts"
                [resolve]="lookups.resolveAccount"
              />
            </mep-field>
          </div>
          @if (assets().length > 1) {
            <button type="button" class="mep-link-button" (click)="remove($index)">Bỏ tài sản này</button>
          }
        </fieldset>
      }
      <button type="button" class="mep-link-button" (click)="add()">+ Thêm tài sản</button>
      @if (linesError(); as text) {
        <p class="mep-form-error" role="alert">{{ text }}</p>
      }
      <p class="mep-form-total">Cộng nguyên giá, chưa thuế: <mep-money [value]="total()" /></p>
      <p class="mep-form-hint">Hóa đơn ghi sổ xong thì mỗi tài sản có một thẻ, mã thẻ là số hóa đơn kèm số thứ tự.</p>
      <div class="mep-form-actions">
        <button type="submit" class="mep-button" [disabled]="busy()">{{ busy() ? 'Đang lưu…' : 'Lưu nháp' }}</button>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="busy()" (click)="cancelled.emit()">
          Hủy bỏ
        </button>
      </div>
    </form>
  `,
})
export class AssetInvoiceForm extends InvoiceEntry {
  protected override readonly linesField = 'assetLines';
  protected override readonly lineNoun = 'tài sản';
  protected override readonly maxLines = 50;

  protected readonly vatOptions = VAT_OPTIONS;
  protected readonly resolveOrgUnit = this.lookups.resolve('ORG_UNIT');
  protected readonly assetAccounts = this.lookups.accounts('211', '213');
  protected readonly accumulatedAccounts = this.lookups.accounts('214');
  protected readonly expenseAccounts = this.lookups.accounts('627', '641', '642');

  protected readonly lines = new FormArray<LineForm>([]);
  protected readonly form = new FormGroup({ ...headerControls(), assetLines: this.lines });
  protected readonly assets = signal<readonly LineForm[]>([]);

  constructor() {
    super();
    this.lines.valueChanges.pipe(takeUntilDestroyed()).subscribe(() => {
      this.assets.set([...this.lines.controls]);
      this.total.set(
        sum(
          this.lines.controls
            .map(({ controls: { amount } }) => amount.value ?? '0')
            .filter((amount) => isValidDecimal(amount)),
        ),
      );
    });
    this.form.controls.orgUnitId.valueChanges
      .pipe(takeUntilDestroyed())
      .subscribe((unit) => this.fillUnit('assetOrgUnitId', unit));
    effect(() => {
      const invoice = this.invoice();
      untracked(() => this.fill(invoice));
    });
  }

  protected isBlank(): boolean {
    return false;
  }

  protected add(): void {
    this.lines.push(this.line());
    this.lines.markAsDirty();
  }

  protected remove(index: number): void {
    this.lines.removeAt(index);
    this.lines.markAsDirty();
  }

  protected submit(): void {
    if (!this.complete()) {
      return;
    }
    const { assetLines, ...header } = this.form.getRawValue();
    this.emit('ASSET', header, {
      assetLines: assetLines.map((line) => ({
        assetName: line.assetName?.trim() ?? '',
        assetOrgUnitId: line.assetOrgUnitId ?? '',
        assetAccount: line.assetAccount ?? '',
        accumulatedAccount: line.accumulatedAccount ?? '',
        expenseAccount: line.expenseAccount ?? '',
        usefulLifeMonths: numberAttribute(line.usefulLifeMonths),
        inServiceDate: line.inServiceDate ?? '',
        amount: line.amount ?? '',
        vatCategory: line.vatCategory as VatCategory,
      })),
    });
  }

  private fill(invoice: SupplierInvoiceView | null): void {
    this.lines.clear();
    this.form.reset(this.headerOf(invoice));
    for (const line of invoice?.assetLines ?? [undefined]) {
      this.lines.push(this.line(line));
    }
  }

  private line(line?: SupplierInvoiceAssetLineView): LineForm {
    const required = (value: string | null) => new FormControl<string | null>(value, Validators.required);
    const ranged = (value: string | null, max: string) =>
      new FormControl<string | null>(value, [Validators.required, decimalRange('1', max)]);
    return new FormGroup({
      assetName: new FormControl<string | null>(line?.assetName ?? null, trimmedLength(1, 200)),
      assetOrgUnitId: required(line?.assetOrgUnitId ?? this.form.controls.orgUnitId.value),
      assetAccount: required(line?.assetAccount ?? null),
      accumulatedAccount: required(line?.accumulatedAccount ?? null),
      expenseAccount: required(line?.expenseAccount ?? null),
      usefulLifeMonths: ranged(line === undefined ? null : String(line.usefulLifeMonths), MAX_MONTHS),
      inServiceDate: required(line?.inServiceDate ?? vietnamToday()),
      amount: ranged(line?.amount ?? null, MAX_NUMBER),
      vatCategory: required(line?.vatCategory ?? 'STANDARD'),
    });
  }
}
