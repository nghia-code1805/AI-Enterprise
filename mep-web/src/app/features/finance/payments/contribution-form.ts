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
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { ApiClient } from '@api/api-client';
import type { ContributionAmounts, PaymentView, PaymentWriteRequest } from '@api/generated';
import { MAX_NUMBER } from '@core/documents';
import { EntryForm } from '@core/forms';
import { relatedData } from '@core/state';
import { monthStart, vietnamToday } from '@shared/dates';
import { compare, sum } from '@shared/decimal/decimal';
import { decimalRange } from '@shared/forms';
import { formatVnd } from '@shared/format';
import { MepDecimalInput, MepField, MepMoney, MepOption, MepSelect } from '@ui';
import { BalanceNote } from '../common/balance-note';
import { CashAccounts } from '../common/cash-accounts';
import { moneyControls, MoneyHeader } from '../common/money-header';
import { NO_SPECIAL_PART } from './payment-form';
import { contributionsDue, PAYMENT_TOPIC } from './payment.store';

export type ContributionPayment = 'INSURANCE' | 'INCOME_TAX';
type Part = keyof ContributionAmounts;

const PARTS: Readonly<Record<ContributionPayment, readonly { key: Part; label: string }[]>> = {
  INSURANCE: [
    { key: 'socialInsurance', label: 'Bảo hiểm xã hội' },
    { key: 'healthInsurance', label: 'Bảo hiểm y tế' },
    { key: 'unemploymentInsurance', label: 'Bảo hiểm thất nghiệp' },
    { key: 'unionFee', label: 'Kinh phí công đoàn' },
  ],
  INCOME_TAX: [{ key: 'incomeTax', label: 'Thuế thu nhập cá nhân' }],
};
const PAYEE: Readonly<Record<ContributionPayment, string>> = {
  INSURANCE: 'Cơ quan bảo hiểm xã hội',
  INCOME_TAX: 'Cơ quan thuế',
};
const NOTHING: ContributionAmounts = {
  socialInsurance: '0',
  healthInsurance: '0',
  unemploymentInsurance: '0',
  unionFee: '0',
  incomeTax: '0',
};

const amount = () => new FormControl<string | null>('0', [Validators.required, decimalRange('0', MAX_NUMBER)]);
const monthOption = (date: string): MepOption => ({
  value: date,
  label: `Tháng ${date.slice(5, 7)}/${date.slice(0, 4)}`,
});

/** Phiếu nộp bảo hiểm, hoặc thuế thu nhập cá nhân, của một tháng lương: số còn phải nộp điền sẵn, sửa bớt được. */
@Component({
  selector: 'mep-contribution-form',
  imports: [ReactiveFormsModule, BalanceNote, MepDecimalInput, MepField, MepMoney, MepSelect, MoneyHeader],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <mep-money-header [controls]="form.controls" partyLabel="Nơi nhận tiền" [kept]="payment()?.cashAccountId ?? null">
        <mep-field party label="Tháng lương" required [control]="form.controls.month">
          <mep-select [formControl]="form.controls.month" [options]="months()" />
        </mep-field>
      </mep-money-header>
      <h2>Số nộp</h2>
      @if (owner() === null) {
        <p class="mep-form-hint">Chọn quỹ để thấy số còn phải nộp của pháp nhân đó.</p>
      } @else if (due.failed()) {
        <p class="mep-note" role="alert">
          Chưa lấy được số còn phải nộp. Bạn phải có quyền chi ở cả pháp nhân, vì bảo hiểm và thuế nộp chung một pháp
          nhân.
          <button type="button" class="mep-link-button" (click)="due.reload()">Thử lại</button>
        </p>
      } @else if (nothingDue()) {
        <p class="mep-form-hint" data-testid="nothing-due">Tháng này không còn số nào phải nộp.</p>
      }
      <div class="mep-form-grid" formGroupName="amounts">
        @for (part of parts(); track part.key) {
          <mep-field
            [label]="part.label"
            required
            [control]="form.controls.amounts.controls[part.key]"
            [hint]="hintOf(part.key)"
          >
            <mep-decimal-input [formControl]="form.controls.amounts.controls[part.key]" kind="money" />
          </mep-field>
        }
      </div>
      @if (partError(); as text) {
        <p class="mep-form-error" role="alert">{{ text }}</p>
      }
      <p class="mep-form-total">Số tiền chi: <mep-money [value]="total()" /></p>
      <mep-balance-note [cashAccountId]="cashAccountId()" [amount]="total()" />
      <div class="mep-form-actions">
        <button type="submit" class="mep-button" [disabled]="busy()">{{ busy() ? 'Đang lưu…' : 'Lưu nháp' }}</button>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="busy()" (click)="cancelled.emit()">
          Hủy bỏ
        </button>
      </div>
    </form>
  `,
})
export class ContributionForm extends EntryForm {
  readonly kind = input.required<ContributionPayment>();
  readonly payment = input<PaymentView | null>(null);
  readonly submitted = output<PaymentWriteRequest>();

  private readonly api = inject(ApiClient);
  private readonly accounts = inject(CashAccounts);
  protected readonly form = new FormGroup({
    ...moneyControls(),
    month: new FormControl<string | null>(null, Validators.required),
    amounts: new FormGroup({
      socialInsurance: amount(),
      healthInsurance: amount(),
      unemploymentInsurance: amount(),
      unionFee: amount(),
      incomeTax: amount(),
    }),
  });

  protected readonly cashAccountId = signal<string | null>(null);
  private readonly month = signal<string | null>(null);
  protected readonly total = signal('0');
  protected readonly partError = signal<string | null>(null);
  protected readonly parts = computed(() => PARTS[this.kind()]);
  /** Mười hai tháng gần đây, và tháng của bản nháp nếu cũ hơn. */
  protected readonly months = computed<readonly MepOption[]>(() => {
    const today = vietnamToday();
    const recent = Array.from({ length: 12 }, (_value, back) => monthStart(today, -back));
    const month = this.month();
    return (month === null || recent.includes(month) ? recent : [...recent, month]).map(monthOption);
  });

  protected readonly owner = computed(() => {
    const orgUnitId = this.accounts.find(this.cashAccountId())?.orgUnitId ?? null;
    const month = this.month();
    return orgUnitId === null || month === null ? null : { id: `${orgUnitId} ${month}`, orgUnitId, month };
  });
  protected readonly due = relatedData<{ id: string; orgUnitId: string; month: string }, ContributionAmounts | null>(
    this.owner,
    [PAYMENT_TOPIC],
    null,
    ({ orgUnitId, month }) => contributionsDue(this.api, orgUnitId, month),
  );
  protected readonly nothingDue = computed(() => {
    const due = this.due.data();
    return due !== null && this.parts().every(({ key }) => compare(due[key], '0') === 0);
  });

  constructor() {
    super();
    const { cashAccountId, month, amounts, partyName, docDate, description } = this.form.controls;
    cashAccountId.valueChanges.pipe(takeUntilDestroyed()).subscribe((id) => this.cashAccountId.set(id));
    month.valueChanges.pipe(takeUntilDestroyed()).subscribe((value) => this.month.set(value));
    amounts.valueChanges.pipe(takeUntilDestroyed()).subscribe(() => {
      this.partError.set(null);
      this.total.set(sum(Object.values(amounts.getRawValue()).map((value) => value ?? '0')));
    });
    effect(() => {
      const payment = this.payment();
      const kind = this.kind();
      untracked(() => {
        partyName.reset(payment?.payeeName ?? PAYEE[kind]);
        docDate.reset(payment?.docDate ?? vietnamToday());
        description.reset(payment?.description ?? null);
        cashAccountId.reset(payment?.cashAccountId ?? null);
        month.reset(payment?.contribution?.month ?? monthStart(vietnamToday(), -1));
        amounts.reset(payment?.contribution?.amounts ?? NOTHING);
      });
    });
    // Người dùng chưa gõ số nào thì điền số còn phải nộp; bản nháp giữ số đã lưu.
    effect(() => {
      const due = this.due.data();
      const draft = this.payment() !== null;
      const parts = this.parts();
      untracked(() => {
        if (due !== null && !draft && amounts.pristine) {
          amounts.reset({ ...NOTHING, ...Object.fromEntries(parts.map(({ key }) => [key, due[key]])) });
        }
      });
    });
    effect(() => {
      const due = this.due.data();
      const parts = this.parts();
      untracked(() => {
        for (const { key } of parts) {
          const control = amounts.controls[key];
          control.setValidators([Validators.required, decimalRange('0', due?.[key] ?? MAX_NUMBER)]);
          control.updateValueAndValidity({ emitEvent: false });
        }
      });
    });
  }

  protected hintOf(key: Part): string {
    const due = this.due.data();
    return due === null ? '' : `Còn phải nộp ${formatVnd(due[key])}`;
  }

  protected submit(): void {
    if (!this.complete()) {
      return;
    }
    if (compare(this.total(), '0') === 0) {
      this.partError.set('Nhập ít nhất một số nộp lớn hơn 0.');
      return;
    }
    const { cashAccountId, docDate, partyName, description, month, amounts } = this.form.getRawValue();
    this.submitted.emit({
      ...NO_SPECIAL_PART,
      kind: this.kind(),
      cashAccountId: cashAccountId ?? '',
      orgUnitId: this.accounts.find(cashAccountId)?.orgUnitId ?? this.payment()?.orgUnitId ?? '',
      docDate: docDate ?? '',
      supplierId: null,
      customerId: null,
      supplierBankAccountId: null,
      customerBankAccountId: null,
      payeeName: partyName?.trim() ?? '',
      amount: this.total(),
      description: description?.trim() ?? '',
      lines: [],
      contribution: {
        month: month ?? '',
        socialInsurance: amounts.socialInsurance ?? '0',
        healthInsurance: amounts.healthInsurance ?? '0',
        unemploymentInsurance: amounts.unemploymentInsurance ?? '0',
        unionFee: amounts.unionFee ?? '0',
        incomeTax: amounts.incomeTax ?? '0',
      },
    });
  }

  protected override fieldOf(field: string): string {
    return field === 'payeeName'
      ? 'partyName'
      : field === 'contribution.month'
        ? 'month'
        : field.replace(/^contribution\./, 'amounts.');
  }

  protected override showErrors(error: Parameters<EntryForm['showErrors']>[0]): void {
    this.partError.set(
      error.errors.find(({ field }) => field === 'contribution' || field === 'amount')?.message ?? null,
    );
    super.showErrors(error);
  }
}
