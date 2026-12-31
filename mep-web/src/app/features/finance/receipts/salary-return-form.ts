import { ChangeDetectionStrategy, Component, effect, inject, input, output, signal, untracked } from '@angular/core';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { ApiClient } from '@api/api-client';
import type { ReceiptView, ReceiptWriteRequest, SalaryReturn } from '@api/generated';
import { noLine } from '@core/documents';
import { EntryForm } from '@core/forms';
import type { ApiError } from '@core/errors';
import { relatedData } from '@core/state';
import { vietnamToday } from '@shared/dates';
import { sum } from '@shared/decimal/decimal';
import { formatViDate, formatVnd } from '@shared/format';
import { textOrNull, trimmedLength } from '@shared/forms';
import { MepField, MepLineColumn, MepLineGrid, MepMoney, MepTextInput } from '@ui';
import { CashAccounts } from '../common/cash-accounts';
import { moneyControls, MoneyHeader } from '../common/money-header';
import { openSalaryReturns } from './receipt.store';

type ReturnLine = FormGroup<{
  picked: FormControl<boolean>;
  payoutLineId: FormControl<string>;
  payrollNo: FormControl<string>;
  accountSuffix: FormControl<string | null>;
  returnedOn: FormControl<string | null>;
  amount: FormControl<string>;
}>;

/** Phiếu thu lương ngân hàng trả lại: tích các khoản nhân sự đã ghi nhận, số tiền là tổng của chúng. Không có tên người. */
@Component({
  selector: 'mep-salary-return-form',
  imports: [ReactiveFormsModule, MepField, MepLineGrid, MepMoney, MepTextInput, MoneyHeader],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <mep-money-header
        [controls]="form.controls"
        partyLabel="Bên trả lại"
        kind="BANK"
        [kept]="receipt()?.cashAccountId ?? null"
      >
        <mep-field label="Số tham chiếu của ngân hàng" [control]="form.controls.bankRef">
          <mep-text-input [formControl]="form.controls.bankRef" [maxLength]="100" />
        </mep-field>
      </mep-money-header>
      <h2>Khoản lương bị trả lại</h2>
      @if (open.failed()) {
        <p class="mep-note" role="alert">
          Chưa tải được các khoản lương bị trả lại.
          <button type="button" class="mep-link-button" (click)="open.reload()">Thử lại</button>
        </p>
      } @else if (open.data() === null) {
        <p class="mep-form-hint" role="status">Đang tải…</p>
      } @else if (rowCount() === 0) {
        <p class="mep-form-hint">Không có khoản nào. Nhân sự ghi nhận ngân hàng trả lại ở đợt chi lương trước.</p>
      } @else {
        <mep-line-grid
          label="Khoản lương bị trả lại"
          [lines]="lines"
          [columns]="columns"
          [createLine]="noLine"
          [canAdd]="false"
          [canRemove]="false"
        />
      }
      @if (linesError(); as text) {
        <p class="mep-form-error" role="alert">{{ text }}</p>
      }
      <p class="mep-form-total">Số tiền thu: <mep-money [value]="total()" /></p>
      <div class="mep-form-actions">
        <button type="submit" class="mep-button" [disabled]="busy()">{{ busy() ? 'Đang lưu…' : 'Lưu nháp' }}</button>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="busy()" (click)="cancelled.emit()">
          Hủy bỏ
        </button>
      </div>
    </form>
  `,
})
export class SalaryReturnForm extends EntryForm {
  readonly receipt = input<ReceiptView | null>(null);
  readonly submitted = output<ReceiptWriteRequest>();

  private readonly api = inject(ApiClient);
  private readonly accounts = inject(CashAccounts);
  protected readonly noLine = noLine;
  protected readonly lines = new FormArray<ReturnLine>([]);
  protected readonly form = new FormGroup({
    ...moneyControls(),
    bankRef: new FormControl<string | null>(null, trimmedLength(0, 100)),
    lines: this.lines,
  });
  protected readonly linesError = signal<string | null>(null);
  protected readonly total = signal('0');
  protected readonly rowCount = signal(0);
  protected readonly open = relatedData<{ id: string }, readonly SalaryReturn[] | null>(
    signal({ id: 'salary-returns' }),
    [],
    null,
    () => openSalaryReturns(this.api),
  );

  protected readonly columns: readonly MepLineColumn[] = [
    { field: 'picked', header: 'Chọn', kind: 'check', width: '4rem' },
    { field: 'payrollNo', header: 'Bảng lương', kind: 'display', text: ({ payrollNo }) => String(payrollNo) },
    {
      field: 'accountSuffix',
      header: 'Tài khoản nhận',
      kind: 'display',
      text: ({ accountSuffix }) => (typeof accountSuffix === 'string' ? `••••${accountSuffix}` : '—'),
    },
    {
      field: 'returnedOn',
      header: 'Ngày trả lại',
      kind: 'display',
      text: ({ returnedOn }) => (typeof returnedOn === 'string' ? formatViDate(returnedOn) : '—'),
    },
    {
      field: 'amount',
      header: 'Số tiền',
      kind: 'display',
      numeric: true,
      text: ({ amount }) => formatVnd(String(amount)),
    },
  ];

  constructor() {
    super();
    this.lines.valueChanges.subscribe(() => {
      this.linesError.set(null);
      this.total.set(
        sum(this.lines.controls.map(({ value }) => (value.picked === true ? (value.amount ?? '0') : '0'))),
      );
    });
    effect(() => {
      const receipt = this.receipt();
      untracked(() => {
        const { cashAccountId, docDate, partyName, description, bankRef } = this.form.controls;
        cashAccountId.reset(receipt?.cashAccountId ?? null);
        docDate.reset(receipt?.docDate ?? vietnamToday());
        partyName.reset(receipt?.payerName ?? null);
        description.reset(receipt?.description ?? 'Ngân hàng trả lại lương không chuyển được');
        bankRef.reset(receipt?.bankRef ?? null);
      });
    });
    effect(() => {
      const found = this.open.data();
      const saved = this.receipt()?.salaryLines ?? [];
      untracked(() => this.rebuild(found ?? [], saved));
    });
  }

  protected submit(): void {
    const complete = this.complete();
    const chosen = this.lines.getRawValue().filter(({ picked }) => picked);
    if (chosen.length === 0) {
      this.linesError.set('Chọn ít nhất một khoản.');
      return;
    }
    if (!complete) {
      return;
    }
    const { cashAccountId, docDate, partyName, description, bankRef } = this.form.getRawValue();
    this.submitted.emit({
      kind: 'SALARY_RETURN',
      cashAccountId: cashAccountId ?? '',
      orgUnitId: this.accounts.find(cashAccountId)?.orgUnitId ?? this.receipt()?.orgUnitId ?? '',
      docDate: docDate ?? '',
      customerId: null,
      supplierId: null,
      payerName: partyName?.trim() ?? '',
      amount: this.total(),
      description: description?.trim() ?? '',
      bankRef: textOrNull(bankRef),
      lines: [],
      salaryReturnIds: chosen.map(({ payoutLineId }) => payoutLineId),
    });
  }

  protected override fieldOf(field: string): string {
    return field === 'payerName' ? 'partyName' : field;
  }

  protected override showErrors(error: ApiError): void {
    this.linesError.set(error.errors.find(({ field }) => field === 'salaryReturnIds')?.message ?? null);
    super.showErrors(error);
  }

  private rebuild(found: readonly SalaryReturn[], saved: ReceiptView['salaryLines']): void {
    const chosen = new Set(saved.map(({ payoutLineId }) => payoutLineId));
    const listed = new Set(found.map(({ payoutLineId }) => payoutLineId));
    this.lines.clear();
    for (const row of found) {
      this.lines.push(line(row, chosen.has(row.payoutLineId)));
    }
    for (const row of saved.filter(({ payoutLineId }) => !listed.has(payoutLineId))) {
      this.lines.push(line({ ...row, returnedOn: null }, true));
    }
    this.rowCount.set(this.lines.length);
  }
}

function line(
  row: Pick<SalaryReturn, 'payoutLineId' | 'payrollNo' | 'accountSuffix' | 'amount'> & { returnedOn: string | null },
  picked: boolean,
): ReturnLine {
  const fixed = <T>(value: T) => new FormControl<T>(value, { nonNullable: true });
  return new FormGroup({
    picked: fixed(picked),
    payoutLineId: fixed(row.payoutLineId),
    payrollNo: fixed(row.payrollNo),
    accountSuffix: new FormControl(row.accountSuffix),
    returnedOn: new FormControl(row.returnedOn),
    amount: fixed(row.amount),
  });
}
