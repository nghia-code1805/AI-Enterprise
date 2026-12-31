import {
  ChangeDetectionStrategy,
  Component,
  effect,
  inject,
  input,
  numberAttribute,
  output,
  untracked,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAX_NUMBER } from '@core/documents';
import { EntryForm } from '@core/forms';
import { vietnamToday } from '@shared/dates';
import { compare } from '@shared/decimal/decimal';
import { decimalRange, textOrNull, trimmedLength } from '@shared/forms';
import { Lookups } from '@shared/lookups';
import { MepDateInput, MepDecimalInput, MepField, MepLookup, MepTextInput } from '@ui';
import { CARD, SourceContent, SourceDocument } from './card';

const MAX_MONTHS = '1200';
/** Hao mòn đi theo nhóm nguyên giá: hữu hình 2141, vô hình 2143. */
const ACCUMULATED_OF: Readonly<Record<string, string>> = { '211': '2141', '213': '2143' };

/** Form của chứng từ ghi tăng tài sản và chứng từ ghi nhận chi phí chờ phân bổ: hóa đơn của nhà cung cấp và thẻ sẽ có. */
@Component({
  selector: 'mep-source-form',
  imports: [MepDateInput, MepDecimalInput, MepField, MepLookup, MepTextInput, ReactiveFormsModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <div class="mep-form-grid">
        <mep-field label="Nhà cung cấp" required [control]="form.controls.supplierId">
          <mep-lookup
            formControlName="supplierId"
            placeholder="Gõ mã, tên hoặc mã số thuế"
            [search]="lookups.suppliers"
            [resolve]="resolveSupplier"
          />
        </mep-field>
        <mep-field label="Đơn vị" required [control]="form.controls.orgUnitId">
          <mep-lookup
            formControlName="orgUnitId"
            placeholder="Gõ mã hoặc tên đơn vị"
            [search]="lookups.orgUnits"
            [resolve]="resolveOrgUnit"
          />
        </mep-field>
        <mep-field label="Ngày chứng từ" required [control]="form.controls.docDate">
          <mep-date-input formControlName="docDate" />
        </mep-field>
        <mep-field label="Số hóa đơn" [control]="form.controls.invoiceNo">
          <mep-text-input formControlName="invoiceNo" [maxLength]="50" />
        </mep-field>
        <mep-field label="Ngày hóa đơn" [control]="form.controls.invoiceDate">
          <mep-date-input formControlName="invoiceDate" />
        </mep-field>
        <mep-field class="mep-form-wide" label="Diễn giải" required [control]="form.controls.description">
          <mep-text-input formControlName="description" [maxLength]="1000" />
        </mep-field>
      </div>
      <fieldset class="mep-form-block">
        <legend>Thẻ sẽ có khi duyệt xong</legend>
        <div class="mep-form-grid">
          <mep-field label="Mã thẻ" required [control]="form.controls.code">
            <mep-text-input formControlName="code" [maxLength]="30" />
          </mep-field>
          <mep-field label="Tên" required [control]="form.controls.name">
            <mep-text-input formControlName="name" [maxLength]="200" />
          </mep-field>
          <mep-field
            [label]="names.unit"
            required
            hint="Chi phí hằng tháng tính cho nơi này."
            [control]="form.controls.cardOrgUnitId"
          >
            <mep-lookup
              formControlName="cardOrgUnitId"
              placeholder="Gõ mã hoặc tên đơn vị"
              [search]="lookups.orgUnits"
              [resolve]="resolveOrgUnit"
            />
          </mep-field>
          <mep-field [label]="names.total + ', chưa thuế'" required [control]="form.controls.amount">
            <mep-decimal-input formControlName="amount" kind="money" />
          </mep-field>
          <mep-field
            label="Tiền thuế GTGT được khấu trừ"
            hint="Để trống khi không có."
            [control]="form.controls.vatAmount"
          >
            <mep-decimal-input formControlName="vatAmount" kind="money" />
          </mep-field>
          <mep-field [label]="names.months" required [control]="form.controls.months">
            <mep-decimal-input formControlName="months" kind="integer" />
          </mep-field>
          <mep-field [label]="names.start" required [hint]="names.startHint" [control]="form.controls.start">
            <mep-date-input formControlName="start" />
          </mep-field>
        </div>
      </fieldset>
      <fieldset class="mep-form-block">
        <legend>Tài khoản</legend>
        <div class="mep-form-grid">
          <mep-field [label]="names.account" required [control]="form.controls.account">
            <mep-lookup
              formControlName="account"
              [placeholder]="names.accountHint"
              [search]="accounts"
              [resolve]="lookups.resolveAccount"
            />
          </mep-field>
          @if (hasAccumulated) {
            <mep-field label="Tài khoản hao mòn" required [control]="form.controls.accumulatedAccount">
              <mep-lookup
                formControlName="accumulatedAccount"
                placeholder="214"
                [search]="accumulatedAccounts"
                [resolve]="lookups.resolveAccount"
              />
            </mep-field>
          }
          <mep-field [label]="names.expenseAccount" required [control]="form.controls.expenseAccount">
            <mep-lookup
              formControlName="expenseAccount"
              placeholder="627, 641 hoặc 642"
              [search]="expenseAccounts"
              [resolve]="lookups.resolveAccount"
            />
          </mep-field>
          <mep-field label="Tài khoản thuế GTGT" hint="Chỉ cần khi có tiền thuế." [control]="form.controls.vatAccount">
            <mep-lookup
              formControlName="vatAccount"
              placeholder="133"
              [search]="vatAccounts"
              [resolve]="lookups.resolveAccount"
            />
          </mep-field>
        </div>
      </fieldset>
      <div class="mep-form-actions">
        <button type="submit" class="mep-button" [disabled]="busy()">{{ busy() ? 'Đang lưu…' : 'Lưu nháp' }}</button>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="busy()" (click)="cancelled.emit()">
          Hủy bỏ
        </button>
      </div>
    </form>
  `,
})
export class SourceForm extends EntryForm {
  /** Bản nháp đang sửa; `null` là lập mới. */
  readonly document = input<SourceDocument | null>(null);
  readonly submitted = output<SourceContent>();

  private readonly meta = inject(CARD);
  protected readonly names = this.meta.names;
  protected readonly lookups = inject(Lookups);
  protected readonly resolveSupplier = this.lookups.resolve('SUPPLIER');
  protected readonly resolveOrgUnit = this.lookups.resolve('ORG_UNIT');
  protected readonly accounts = this.lookups.accounts(...this.meta.source.accountPrefixes);
  protected readonly accumulatedAccounts = this.lookups.accounts('214');
  protected readonly expenseAccounts = this.lookups.accounts('627', '641', '642');
  protected readonly vatAccounts = this.lookups.accounts('133');
  protected readonly hasAccumulated = this.meta.kind === 'FIXED_ASSET';
  protected override readonly fieldOfCode = { 'MEP-ACC-ASSET-CODE-TAKEN': 'code' };

  protected readonly form = new FormGroup({
    supplierId: new FormControl<string | null>(null, Validators.required),
    orgUnitId: new FormControl<string | null>(null, Validators.required),
    docDate: new FormControl<string | null>(null, Validators.required),
    invoiceNo: new FormControl<string | null>(null),
    invoiceDate: new FormControl<string | null>(null),
    description: new FormControl<string | null>(null, trimmedLength(1, 1000)),
    code: new FormControl<string | null>(null, trimmedLength(1, 30)),
    name: new FormControl<string | null>(null, trimmedLength(1, 200)),
    cardOrgUnitId: new FormControl<string | null>(null, Validators.required),
    amount: new FormControl<string | null>(null, [Validators.required, decimalRange('1', MAX_NUMBER)]),
    vatAmount: new FormControl<string | null>(null, decimalRange('0', MAX_NUMBER)),
    months: new FormControl<string | null>(null, [Validators.required, decimalRange('1', MAX_MONTHS)]),
    start: new FormControl<string | null>(null, Validators.required),
    account: new FormControl<string | null>(null, Validators.required),
    accumulatedAccount: new FormControl<string | null>(null, this.hasAccumulated ? Validators.required : null),
    expenseAccount: new FormControl<string | null>(null, Validators.required),
    vatAccount: new FormControl<string | null>(null),
  });

  constructor() {
    super();
    effect(() => {
      const document = this.document();
      untracked(() => this.fill(document));
    });
    const { orgUnitId, cardOrgUnitId, account, accumulatedAccount, vatAmount, vatAccount } = this.form.controls;
    // Điền giúp ô còn trống; ô đã có thì để nguyên cho người dùng.
    const suggest = (control: FormControl<string | null>, value: string | null | undefined): void => {
      if (control.value === null && value !== null && value !== undefined) {
        control.setValue(value);
      }
    };
    orgUnitId.valueChanges.pipe(takeUntilDestroyed()).subscribe((id) => suggest(cardOrgUnitId, id));
    vatAmount.valueChanges.pipe(takeUntilDestroyed()).subscribe((amount) => {
      if (hasVat(amount)) {
        suggest(vatAccount, this.meta.source.vatAccount);
      }
    });
    if (this.hasAccumulated) {
      account.valueChanges
        .pipe(takeUntilDestroyed())
        .subscribe((code) => suggest(accumulatedAccount, ACCUMULATED_OF[code?.slice(0, 3) ?? '']));
    }
  }

  protected submit(): void {
    const { vatAccount, vatAmount } = this.form.controls;
    const taxed = hasVat(vatAmount.value);
    vatAccount.updateValueAndValidity();
    if (taxed && vatAccount.value === null) {
      vatAccount.setErrors({ required: true });
    }
    if (!this.complete()) {
      return;
    }
    const value = this.form.getRawValue();
    this.submitted.emit({
      orgUnitId: value.orgUnitId ?? '',
      docDate: value.docDate ?? '',
      supplierId: value.supplierId ?? '',
      invoiceNo: textOrNull(value.invoiceNo),
      invoiceDate: value.invoiceDate,
      code: value.code?.trim() ?? '',
      name: value.name?.trim() ?? '',
      cardOrgUnitId: value.cardOrgUnitId ?? '',
      account: value.account ?? '',
      accumulatedAccount: value.accumulatedAccount,
      expenseAccount: value.expenseAccount ?? '',
      vatAccount: taxed ? value.vatAccount : null,
      amount: value.amount ?? '',
      vatAmount: taxed ? value.vatAmount : null,
      months: numberAttribute(value.months),
      start: value.start ?? '',
      description: value.description?.trim() ?? '',
    });
  }

  protected override fieldOf(field: string): string {
    return this.meta.source.fields[field] ?? field;
  }

  private fill(document: SourceDocument | null): void {
    const unit = this.ownUnit(`${this.meta.source.permission}:create`);
    this.form.reset(
      document === null
        ? {
            orgUnitId: unit,
            cardOrgUnitId: unit,
            docDate: vietnamToday(),
            start: vietnamToday(),
            account: this.meta.source.account,
          }
        : {
            ...document,
            months: String(document.months),
            vatAmount: hasVat(document.vatAmount) ? document.vatAmount : null,
          },
      { emitEvent: false },
    );
  }
}

const hasVat = (amount: string | null): boolean => amount !== null && compare(amount, '0') > 0;
