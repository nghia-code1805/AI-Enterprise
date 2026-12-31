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
import type { ReceiptKind, ReceiptView, ReceiptWriteRequest } from '@api/generated';
import { SessionStore } from '@core/session';
import { vietnamToday } from '@shared/dates';
import { sum } from '@shared/decimal/decimal';
import { textOrNull, trimmedLength } from '@shared/forms';
import { LabelStore } from '@shared/labels';
import { Lookups } from '@shared/lookups';
import { MepDecimalInput, MepField, MepLookup, MepTextInput } from '@ui';
import { distinctUntilChanged, of, switchMap } from 'rxjs';
import { CashAccounts } from '../common/cash-accounts';
import { DebtForm } from '../common/debt-form';
import { DebtLines } from '../common/debt-lines';
import { DebtTable } from '../common/debt-table';
import { moneyControls, MoneyHeader } from '../common/money-header';

/**
 * Điều đã biết khi mở form lập mới: bấm từ một hóa đơn bán thì có sẵn khách hàng và khoản nợ, bấm từ một giao dịch trên sao kê thì có sẵn
 * quỹ, ngày, số tiền, số tham chiếu và nội dung.
 */
export interface ReceiptStart {
  partnerId: string | null;
  settleDocId: string | null;
  cashAccountId: string | null;
  docDate: string | null;
  amount: string | null;
  bankRef: string | null;
  description: string | null;
}

const NOTHING_KNOWN: ReceiptStart = {
  partnerId: null,
  settleDocId: null,
  cashAccountId: null,
  docDate: null,
  amount: null,
  bankRef: null,
  description: null,
};

type PartnerReceipt = Exclude<ReceiptKind, 'SALARY_RETURN'>;

/** Phiếu thu của khách hàng, hoặc của nhà cung cấp hoàn tiền: chọn đối tác, tích các khoản nợ được đóng (TK-290). */
@Component({
  selector: 'mep-receipt-form',
  imports: [ReactiveFormsModule, DebtTable, MepDecimalInput, MepField, MepLookup, MepTextInput, MoneyHeader],
  providers: [DebtLines],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <mep-money-header
        [controls]="form.controls"
        partyLabel="Người nộp tiền"
        [kind]="onlyBank ? 'BANK' : null"
        [kept]="receipt()?.cashAccountId ?? null"
      >
        <mep-field
          party
          [label]="ofCustomer() ? 'Khách hàng' : 'Nhà cung cấp'"
          required
          [control]="form.controls.partnerId"
        >
          <mep-lookup
            [formControl]="form.controls.partnerId"
            placeholder="Gõ mã, tên hoặc mã số thuế"
            [search]="ofCustomer() ? lookups.customers : lookups.suppliers"
            [resolve]="ofCustomer() ? resolveCustomer : resolveSupplier"
          />
        </mep-field>
        <mep-field label="Số tiền thu" required [control]="amount" hint="Tự điền bằng tổng các khoản đã chọn">
          <mep-decimal-input [formControl]="amount" kind="money" />
        </mep-field>
        @if (bank()) {
          <mep-field
            label="Số tham chiếu của ngân hàng"
            [control]="form.controls.bankRef"
            hint="Có thì đối chiếu sao kê tự khớp được"
          >
            <mep-text-input [formControl]="form.controls.bankRef" [maxLength]="100" />
          </mep-field>
        }
      </mep-money-header>
      <h2>Khoản nợ được đóng</h2>
      <mep-debt-table
        [amount]="shownAmount()"
        [error]="linesError()"
        [prompt]="
          ofCustomer() ? 'Chọn khách hàng để thấy các khoản còn nợ.' : 'Chọn nhà cung cấp để thấy các khoản phải hoàn.'
        "
        [emptyText]="
          ofCustomer()
            ? 'Khách hàng này không còn nợ khoản nào. Tiền thu sẽ là tiền khách trả trước.'
            : 'Nhà cung cấp này không có khoản nào phải hoàn lại.'
        "
        [extraText]="ofCustomer() ? 'là tiền khách trả trước, chưa đóng khoản nào.' : 'chưa gắn với khoản nào.'"
      />
      <div class="mep-form-actions">
        <button type="submit" class="mep-button" [disabled]="busy()">{{ busy() ? 'Đang lưu…' : 'Lưu nháp' }}</button>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="busy()" (click)="cancelled.emit()">
          Hủy bỏ
        </button>
      </div>
    </form>
  `,
})
export class ReceiptForm extends DebtForm {
  readonly kind = input.required<PartnerReceipt>();
  /** Bản nháp đang sửa; `null` là lập mới. */
  readonly receipt = input<ReceiptView | null>(null);
  readonly start = input<ReceiptStart>(NOTHING_KNOWN);
  readonly submitted = output<ReceiptWriteRequest>();

  protected readonly lookups = inject(Lookups);
  protected readonly resolveCustomer = this.lookups.resolve('CUSTOMER');
  protected readonly resolveSupplier = this.lookups.resolve('SUPPLIER');
  private readonly accounts = inject(CashAccounts);
  private readonly labels = inject(LabelStore);
  /** Kế toán viên chỉ lập được phiếu thu vào tài khoản ngân hàng; tiền mặt là việc của thủ quỹ (TK-285). */
  protected readonly onlyBank = !inject(SessionStore).can('finance.receipt:create');

  protected readonly form = new FormGroup({
    ...moneyControls(),
    partnerId: new FormControl<string | null>(null, Validators.required),
    amount: this.amount,
    bankRef: new FormControl<string | null>(null, trimmedLength(0, 100)),
    lines: this.debts.array,
  });

  protected readonly ofCustomer = computed(() => this.kind() === 'CUSTOMER');
  private readonly accountId = signal<string | null>(null);
  protected readonly bank = computed(() => this.accounts.find(this.accountId())?.kind === 'BANK');

  constructor() {
    super();
    const { partnerId, cashAccountId, partyName } = this.form.controls;
    cashAccountId.valueChanges.pipe(takeUntilDestroyed()).subscribe((id) => this.accountId.set(id));
    partnerId.valueChanges
      .pipe(
        distinctUntilChanged(),
        switchMap((id) => {
          this.showDebts(id);
          return id === null || !partyName.pristine || partyName.value !== null
            ? of(null)
            : this.labels.find(this.ofCustomer() ? 'CUSTOMER' : 'SUPPLIER', id);
        }),
        takeUntilDestroyed(),
      )
      .subscribe((partner) => {
        // Người nộp thường là chính đối tác; đã gõ tên người khác thì giữ.
        if (partner !== null && partyName.pristine) {
          partyName.setValue(partner.name);
        }
      });
    effect(() => {
      const receipt = this.receipt();
      this.kind();
      untracked(() => this.fill(receipt));
    });
  }

  protected submit(): void {
    if (!this.settled(false)) {
      return;
    }
    const { cashAccountId, docDate, partyName, description, partnerId, bankRef } = this.form.getRawValue();
    const customer = this.ofCustomer();
    this.submitted.emit({
      kind: this.kind(),
      cashAccountId: cashAccountId ?? '',
      orgUnitId: this.accounts.find(cashAccountId)?.orgUnitId ?? this.receipt()?.orgUnitId ?? '',
      docDate: docDate ?? '',
      customerId: customer ? partnerId : null,
      supplierId: customer ? null : partnerId,
      payerName: partyName?.trim() ?? '',
      amount: this.amount.value ?? '',
      description: description?.trim() ?? '',
      bankRef: this.bank() ? textOrNull(bankRef) : null,
      lines: this.debts.toRequest(),
      salaryReturnIds: null,
    });
  }

  protected override fieldOf(field: string): string {
    return PARTY_FIELD[field] ?? super.fieldOf(field);
  }

  private fill(receipt: ReceiptView | null): void {
    const start = this.start();
    const { settleDocId } = start;
    const partner = receipt === null ? start.partnerId : (receipt.customerId ?? receipt.supplierId);
    this.debts.begin(receipt === null ? null : partner, receipt?.lines ?? [], receipt === null ? settleDocId : null);
    // Bản nháp để trống ô nào thì ô đó vẫn trống; điều đã biết chỉ điền khi lập mới.
    const saved = receipt ?? start;
    this.startAmount(saved.amount, allocatedOf(receipt));
    const { partyName, partnerId, ...others } = this.form.controls;
    partyName.reset(receipt?.payerName ?? null);
    partnerId.reset(partner);
    others.cashAccountId.reset(saved.cashAccountId);
    others.docDate.reset(saved.docDate ?? vietnamToday());
    others.description.reset(saved.description);
    others.bankRef.reset(saved.bankRef);
    this.showDebts(partner);
  }

  private showDebts(partnerId: string | null): void {
    this.debts.show(this.ofCustomer() ? 'CUSTOMER_DEBT' : 'SUPPLIER_CREDIT', partnerId);
  }
}

const PARTY_FIELD: Readonly<Record<string, string>> = {
  payerName: 'partyName',
  customerId: 'partnerId',
  supplierId: 'partnerId',
};

const allocatedOf = (receipt: ReceiptView | null): string =>
  receipt === null ? '0' : sum(receipt.lines.map(({ amount }) => amount));
