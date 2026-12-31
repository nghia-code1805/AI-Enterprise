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
import type { PaymentView, PaymentWriteRequest } from '@api/generated';
import { vietnamToday } from '@shared/dates';
import { compare, sum } from '@shared/decimal/decimal';
import { LabelStore } from '@shared/labels';
import { Lookups } from '@shared/lookups';
import { MepDecimalInput, MepField, MepLookup } from '@ui';
import { distinctUntilChanged, of, switchMap } from 'rxjs';
import { BalanceNote } from '../common/balance-note';
import { CashAccounts } from '../common/cash-accounts';
import { DebtForm } from '../common/debt-form';
import { DebtLines } from '../common/debt-lines';
import { DebtTable } from '../common/debt-table';
import { moneyControls, MoneyHeader } from '../common/money-header';
import { PayeeAccount } from './payee-account';

/** Điều đã biết khi mở form lập mới: bấm từ một hóa đơn mua thì có sẵn nhà cung cấp và khoản nợ. */
export interface PaymentStart {
  partnerId: string | null;
  settleDocId: string | null;
}

export type PartnerPayment = 'SUPPLIER' | 'CUSTOMER_REFUND';

const PARTY_FIELD: Readonly<Record<string, string>> = {
  payeeName: 'partyName',
  customerId: 'partnerId',
  supplierId: 'partnerId',
  supplierBankAccountId: 'accountId',
  customerBankAccountId: 'accountId',
};

/** Các phần chỉ có ở phiếu chi lương, bảo hiểm, thuế. */
export const NO_SPECIAL_PART = { payableId: null, lateReason: null, contribution: null, taxLines: null } as const;

/** Phiếu trả nhà cung cấp, hoặc trả lại tiền cho khách hàng: chọn đối tác, tài khoản nhận, tích các khoản được trả (TK-290). */
@Component({
  selector: 'mep-payment-form',
  imports: [
    ReactiveFormsModule,
    BalanceNote,
    DebtTable,
    MepDecimalInput,
    MepField,
    MepLookup,
    MoneyHeader,
    PayeeAccount,
  ],
  providers: [DebtLines],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <mep-money-header
        [controls]="form.controls"
        partyLabel="Người nhận tiền"
        [kept]="payment()?.cashAccountId ?? null"
      >
        <mep-field
          party
          [label]="toSupplier() ? 'Nhà cung cấp' : 'Khách hàng'"
          required
          [control]="form.controls.partnerId"
        >
          <mep-lookup
            [formControl]="form.controls.partnerId"
            placeholder="Gõ mã, tên hoặc mã số thuế"
            [search]="toSupplier() ? lookups.suppliers : lookups.customers"
            [resolve]="toSupplier() ? resolveSupplier : resolveCustomer"
          />
        </mep-field>
        <mep-field label="Số tiền chi" required [control]="amount" hint="Tự điền bằng tổng các khoản đã chọn">
          <mep-decimal-input [formControl]="amount" kind="money" />
        </mep-field>
      </mep-money-header>
      <mep-balance-note [cashAccountId]="cashAccountId()" [amount]="shownAmount()" />
      @if (bank()) {
        <mep-payee-account
          [control]="form.controls.accountId"
          [kind]="toSupplier() ? 'SUPPLIER' : 'CUSTOMER'"
          [partnerId]="partnerId()"
        />
      }
      <h2>{{ toSupplier() ? 'Khoản nợ được trả' : 'Khoản đang nợ khách hàng' }}</h2>
      <mep-debt-table
        [amount]="shownAmount()"
        [error]="linesError()"
        [prompt]="
          toSupplier()
            ? 'Chọn nhà cung cấp để thấy các khoản còn nợ.'
            : 'Chọn khách hàng để thấy các khoản đang nợ khách.'
        "
        [emptyText]="
          toSupplier()
            ? 'Không còn nợ nhà cung cấp này khoản nào. Tiền chi sẽ là tiền trả trước.'
            : 'Không có khoản nào đang nợ khách hàng này, nên không lập được phiếu trả lại tiền.'
        "
        [extraText]="toSupplier() ? 'là tiền trả trước cho nhà cung cấp, chưa đóng khoản nào.' : ''"
      />
      @if (short()) {
        <p class="mep-form-error" role="alert">
          Phiếu trả lại tiền phải bằng đúng tổng các khoản đã chọn. Chọn thêm khoản, hoặc giảm số tiền.
        </p>
      }
      <div class="mep-form-actions">
        <button type="submit" class="mep-button" [disabled]="busy()">{{ busy() ? 'Đang lưu…' : 'Lưu nháp' }}</button>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="busy()" (click)="cancelled.emit()">
          Hủy bỏ
        </button>
      </div>
    </form>
  `,
})
export class PaymentForm extends DebtForm {
  readonly kind = input.required<PartnerPayment>();
  /** Bản nháp đang sửa; `null` là lập mới. */
  readonly payment = input<PaymentView | null>(null);
  readonly start = input<PaymentStart>({ partnerId: null, settleDocId: null });
  readonly submitted = output<PaymentWriteRequest>();

  protected readonly lookups = inject(Lookups);
  protected readonly resolveCustomer = this.lookups.resolve('CUSTOMER');
  protected readonly resolveSupplier = this.lookups.resolve('SUPPLIER');
  private readonly accounts = inject(CashAccounts);
  private readonly labels = inject(LabelStore);

  protected readonly form = new FormGroup({
    ...moneyControls(),
    partnerId: new FormControl<string | null>(null, Validators.required),
    amount: this.amount,
    accountId: new FormControl<string | null>(null, Validators.required),
    lines: this.debts.array,
  });

  protected readonly toSupplier = computed(() => this.kind() === 'SUPPLIER');
  protected readonly cashAccountId = signal<string | null>(null);
  protected readonly partnerId = signal<string | null>(null);
  protected readonly bank = computed(() => this.accounts.find(this.cashAccountId())?.kind === 'BANK');
  /** Trả lại khách thì không có tiền thừa. */
  protected readonly short = computed(() => {
    const amount = this.shownAmount();
    return (
      !this.toSupplier() &&
      amount !== null &&
      this.debts.debts() !== null &&
      compare(amount, this.debts.allocated()) > 0
    );
  });

  constructor() {
    super();
    const { partnerId, cashAccountId, partyName, accountId } = this.form.controls;
    cashAccountId.valueChanges.pipe(takeUntilDestroyed()).subscribe((id) => this.cashAccountId.set(id));
    partnerId.valueChanges
      .pipe(
        distinctUntilChanged(),
        switchMap((id) => {
          if (id !== this.partnerId()) {
            // Tài khoản nhận là của đối tác cũ.
            accountId.setValue(null);
          }
          this.partnerId.set(id);
          this.showDebts(id);
          return id === null || !partyName.pristine || partyName.value !== null
            ? of(null)
            : this.labels.find(this.toSupplier() ? 'SUPPLIER' : 'CUSTOMER', id);
        }),
        takeUntilDestroyed(),
      )
      .subscribe((partner) => {
        if (partner !== null && partyName.pristine) {
          partyName.setValue(partner.name);
        }
      });
    // Quỹ tiền mặt thì không có tài khoản nhận.
    effect(() => {
      const bank = this.bank();
      untracked(() => (bank ? accountId.enable() : accountId.disable()));
    });
    effect(() => {
      const payment = this.payment();
      this.kind();
      untracked(() => this.fill(payment));
    });
  }

  protected submit(): void {
    if (!this.settled(!this.toSupplier()) || this.short()) {
      return;
    }
    const { cashAccountId, docDate, partyName, description, partnerId, accountId } = this.form.getRawValue();
    const supplier = this.toSupplier();
    const account = this.bank() ? accountId : null;
    this.submitted.emit({
      ...NO_SPECIAL_PART,
      kind: this.kind(),
      cashAccountId: cashAccountId ?? '',
      orgUnitId: this.accounts.find(cashAccountId)?.orgUnitId ?? this.payment()?.orgUnitId ?? '',
      docDate: docDate ?? '',
      supplierId: supplier ? partnerId : null,
      customerId: supplier ? null : partnerId,
      supplierBankAccountId: supplier ? account : null,
      customerBankAccountId: supplier ? null : account,
      payeeName: partyName?.trim() ?? '',
      amount: this.amount.value ?? '',
      description: description?.trim() ?? '',
      lines: this.debts.toRequest(),
    });
  }

  protected override fieldOf(field: string): string {
    return PARTY_FIELD[field] ?? super.fieldOf(field);
  }

  private fill(payment: PaymentView | null): void {
    const { partnerId: known, settleDocId } = this.start();
    const partner = payment === null ? known : (payment.supplierId ?? payment.customerId);
    this.debts.begin(payment === null ? null : partner, payment?.lines ?? [], payment === null ? settleDocId : null);
    this.startAmount(payment?.amount ?? null, sum((payment?.lines ?? []).map(({ amount }) => amount)));
    this.partnerId.set(partner);
    const { partyName, partnerId, cashAccountId, docDate, description, accountId } = this.form.controls;
    partyName.reset(payment?.payeeName ?? null);
    accountId.reset(payment?.supplierBankAccountId ?? payment?.customerBankAccountId ?? null);
    partnerId.reset(partner);
    cashAccountId.reset(payment?.cashAccountId ?? null);
    docDate.reset(payment?.docDate ?? vietnamToday());
    description.reset(payment?.description ?? null);
    this.showDebts(partner);
  }

  private showDebts(partnerId: string | null): void {
    this.debts.show(this.toSupplier() ? 'SUPPLIER_DEBT' : 'CUSTOMER_CREDIT', partnerId);
  }
}
