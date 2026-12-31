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
import type { PaymentView, PaymentWriteRequest, SalaryPayable } from '@api/generated';
import { EntryForm } from '@core/forms';
import { relatedData } from '@core/state';
import { vietnamToday } from '@shared/dates';
import { trimmedLength } from '@shared/forms';
import { formatVnd } from '@shared/format';
import { MepField, MepMoney, MepOption, MepSelect, MepTextInput } from '@ui';
import { BalanceNote } from '../common/balance-note';
import { CashAccounts } from '../common/cash-accounts';
import { moneyControls, MoneyHeader } from '../common/money-header';
import { NO_SPECIAL_PART } from './payment-form';
import { openPayables, PAYMENT_TOPIC } from './payment.store';

export type SalaryPayment = 'SALARY' | 'SALARY_ADVANCE';

const FIELD: Readonly<Record<string, string>> = {
  payeeName: 'partyName',
  orgUnitId: 'cashAccountId',
  amount: 'payableId',
};

const monthText = (date: string): string => `${date.slice(5, 7)}/${date.slice(0, 4)}`;

/** Phiếu chi lương hoặc tạm ứng: chọn đợt nhân sự đã lập; số tiền và loại quỹ do đợt quyết định. */
@Component({
  selector: 'mep-salary-payment-form',
  imports: [ReactiveFormsModule, BalanceNote, MepField, MepMoney, MepSelect, MepTextInput, MoneyHeader],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <mep-money-header
        [controls]="form.controls"
        partyLabel="Người nhận tiền"
        [kind]="chosen()?.method ?? null"
        [kept]="payment()?.cashAccountId ?? null"
      >
        <mep-field
          party
          [label]="salary() ? 'Đợt chi lương' : 'Tạm ứng lương'"
          required
          [control]="form.controls.payableId"
        >
          <mep-select [formControl]="form.controls.payableId" [options]="options()" />
        </mep-field>
      </mep-money-header>
      @if (payables.failed()) {
        <p class="mep-note" role="alert">
          Chưa tải được các khoản đang chờ chi.
          <button type="button" class="mep-link-button" (click)="payables.reload()">Thử lại</button>
        </p>
      } @else if (payables.data() !== null && options().length === 0) {
        <p class="mep-note" role="status">
          {{ salary() ? 'Không có đợt chi lương nào đang chờ.' : 'Không có tạm ứng nào đang chờ.' }} Nhân sự lập ở phân
          hệ Nhân sự trước.
        </p>
      }
      @if (chosen(); as payable) {
        <p class="mep-form-hint">
          {{ payable.headcount }} người, trả
          {{
            payable.method === 'BANK' ? 'chuyển khoản nên chọn tài khoản ngân hàng' : 'tiền mặt nên chọn quỹ tiền mặt'
          }}.
        </p>
        @if (payable.changedAccounts > 0) {
          <p class="mep-note" data-testid="payable-changed">
            {{ payable.changedAccounts }} người có tài khoản nhận lương đã đổi sau khi lập đợt. Nhân sự kiểm lại trước
            khi chi.
          </p>
        }
        @if (monthNote(); as note) {
          <p class="mep-note" role="status" data-testid="payable-month">{{ note }}</p>
        }
        @if (late()) {
          <mep-field label="Lý do chi muộn" required [control]="form.controls.lateReason">
            <mep-text-input [formControl]="form.controls.lateReason" [maxLength]="500" />
          </mep-field>
        }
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
export class SalaryPaymentForm extends EntryForm {
  readonly kind = input.required<SalaryPayment>();
  readonly payment = input<PaymentView | null>(null);
  readonly submitted = output<PaymentWriteRequest>();

  private readonly api = inject(ApiClient);
  private readonly accounts = inject(CashAccounts);
  protected readonly form = new FormGroup({
    ...moneyControls(),
    payableId: new FormControl<string | null>(null, Validators.required),
    lateReason: new FormControl<string | null>(null, trimmedLength(10, 500)),
  });

  protected readonly cashAccountId = signal<string | null>(null);
  private readonly payableId = signal<string | null>(null);
  private readonly docDate = signal<string | null>(null);
  protected readonly payables = relatedData<{ id: string }, readonly SalaryPayable[] | null>(
    signal({ id: 'payables' }),
    [PAYMENT_TOPIC],
    null,
    () => openPayables(this.api),
  );

  protected readonly salary = computed(() => this.kind() === 'SALARY');
  /** Khoản phiếu khác đang giữ thì không chọn được. */
  private readonly available = computed(() =>
    (this.payables.data() ?? []).filter(
      ({ kind, paymentId }) => kind === this.kind() && (paymentId === null || paymentId === this.payment()?.id),
    ),
  );
  protected readonly chosen = computed(() => this.available().find(({ id }) => id === this.payableId()) ?? null);
  protected readonly options = computed<readonly MepOption[]>(() => {
    const options = this.available().map(({ id, reference, total }) => ({
      value: id,
      label: `${reference} · ${formatVnd(total)} đồng`,
    }));
    const chosen = this.payableId();
    return chosen === null || options.some(({ value }) => value === chosen)
      ? options
      : [...options, { value: chosen, label: this.payables.data() === null ? 'Đang tải…' : 'Khoản không còn chờ chi' }];
  });
  protected readonly total = computed(() => this.chosen()?.total ?? this.payment()?.amount ?? null);
  /** Ngày chi rơi ra ngoài tháng trả dự kiến của bảng lương. */
  private readonly otherMonth = computed(() => {
    const payDate = this.chosen()?.payDate ?? null;
    const docDate = this.docDate();
    return payDate !== null && docDate !== null && payDate.slice(0, 7) !== docDate.slice(0, 7)
      ? { payDate, docDate }
      : null;
  });
  /** Phần còn lại của bảng lương đã chi một phần thì được chi muộn, kèm lý do. */
  protected readonly late = computed(() => {
    const other = this.otherMonth();
    return this.salary() && other !== null && other.docDate > other.payDate && this.chosen()?.partlyPaid === true;
  });
  protected readonly monthNote = computed(() => {
    const other = this.otherMonth();
    return other === null || this.late()
      ? null
      : `Ngày chi phải trong tháng ${monthText(other.payDate)}, vì thuế của bảng lương đã tính theo tháng đó.`;
  });

  constructor() {
    super();
    const { cashAccountId, payableId, docDate, lateReason, partyName, description } = this.form.controls;
    cashAccountId.valueChanges.pipe(takeUntilDestroyed()).subscribe((id) => this.cashAccountId.set(id));
    docDate.valueChanges.pipe(takeUntilDestroyed()).subscribe((date) => this.docDate.set(date));
    payableId.valueChanges.pipe(takeUntilDestroyed()).subscribe((id) => {
      this.payableId.set(id);
      const payable = this.chosen();
      if (payable !== null && description.pristine) {
        description.setValue(`${this.salary() ? 'Chi lương' : 'Chi tạm ứng lương'} theo ${payable.reference}`);
      }
    });
    effect(() => {
      const late = this.late();
      untracked(() => (late ? lateReason.enable() : lateReason.disable()));
    });
    effect(() => {
      const payment = this.payment();
      this.kind();
      untracked(() => {
        partyName.reset(payment?.payeeName ?? 'Người lao động');
        description.reset(payment?.description ?? null);
        docDate.reset(payment?.docDate ?? vietnamToday());
        lateReason.reset(payment?.lateReason ?? null);
        cashAccountId.reset(payment?.cashAccountId ?? null);
        payableId.reset(payment?.payableId ?? null);
        if (payment !== null) {
          description.reset(payment.description);
        }
      });
    });
  }

  protected submit(): void {
    if (!this.complete()) {
      return;
    }
    const { cashAccountId, docDate, partyName, description, payableId, lateReason } = this.form.getRawValue();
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
      amount: this.total() ?? '',
      description: description?.trim() ?? '',
      lines: [],
      payableId,
      lateReason: this.late() ? (lateReason?.trim() ?? '') : null,
    });
  }

  protected override fieldOf(field: string): string {
    return FIELD[field] ?? field;
  }
}
