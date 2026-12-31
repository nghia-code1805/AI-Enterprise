import { ChangeDetectionStrategy, Component, effect, inject, input, output, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { AbstractControl, FormArray, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { ApiClient } from '@api/api-client';
import type { PaymentView, PaymentWriteRequest, TaxDuesView, TaxType } from '@api/generated';
import { MAX_NUMBER } from '@core/documents';
import type { ApiError } from '@core/errors';
import { LinesForm } from '@core/forms';
import { toStoreError } from '@core/state';
import { monthStart, vietnamToday } from '@shared/dates';
import { compare, sum } from '@shared/decimal/decimal';
import { decimalRange, textOrNull } from '@shared/forms';
import { formatVnd } from '@shared/format';
import { Lookups } from '@shared/lookups';
import { isKeyOf } from '@shared/records';
import { MepField, MepLineColumn, MepLineGrid, MepMoney, MepTextInput } from '@ui';
import { Subject, switchMap } from 'rxjs';
import { BalanceNote } from '../common/balance-note';
import { CashAccounts } from '../common/cash-accounts';
import { moneyControls, MoneyHeader } from '../common/money-header';
import { TAX_TYPE } from '../common/names';
import { NO_SPECIAL_PART } from './payment-form';
import { taxDues } from './payment.store';

const PERIOD = /^2\d{3}(-(0[1-9]|1[0-2]|Q[1-4]))?$/;
const PERIOD_HINT = '2026-06 là tháng, 2026-Q2 là quý, 2026 là năm';
const isTaxType = isKeyOf(TAX_TYPE);
const TYPES = Object.entries(TAX_TYPE).map(([value, { label }]) => ({ value, label }));

type TaxLine = FormGroup<{
  taxType: FormControl<string | null>;
  period: FormControl<string | null>;
  accountCode: FormControl<string | null>;
  amount: FormControl<string | null>;
}>;

/** Tài khoản của dòng: đã chọn, hoặc mặc định của loại thuế. */
const accountOf = (taxType: string | null, accountCode: string | null): string =>
  textOrNull(accountCode) ?? (isTaxType(taxType ?? undefined) ? TAX_TYPE[taxType as TaxType].account : '');

/** Phiếu nộp thuế vào ngân sách, trừ thuế thu nhập cá nhân của lương: mỗi dòng một loại thuế của một kỳ. */
@Component({
  selector: 'mep-tax-form',
  imports: [ReactiveFormsModule, BalanceNote, MepField, MepLineGrid, MepMoney, MepTextInput, MoneyHeader],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <mep-money-header
        [controls]="form.controls"
        partyLabel="Nơi nhận tiền"
        [kept]="payment()?.cashAccountId ?? null"
      />
      <h2>Các khoản thuế</h2>
      <div class="mep-tax-dues">
        <mep-field label="Kỳ thuế" [control]="period" [hint]="periodHint">
          <mep-text-input [formControl]="period" [maxLength]="7" />
        </mep-field>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="loading()" (click)="ask()">
          {{ loading() ? 'Đang lấy…' : 'Lấy số còn phải nộp' }}
        </button>
      </div>
      @for (note of notes(); track note) {
        <p class="mep-note" role="status" data-testid="tax-note">{{ note }}</p>
      }
      <mep-line-grid label="Các khoản thuế" [lines]="lines" [columns]="columns" [createLine]="createLine" />
      @if (linesError(); as text) {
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
  styles: `
    .mep-tax-dues {
      display: flex;
      flex-wrap: wrap;
      gap: 0.75rem;
      align-items: center;
      margin-bottom: 0.75rem;
    }
    .mep-tax-dues mep-field {
      flex: 0 1 22rem;
    }
  `,
})
export class TaxForm extends LinesForm {
  readonly payment = input<PaymentView | null>(null);
  readonly submitted = output<PaymentWriteRequest>();

  private readonly api = inject(ApiClient);
  private readonly accounts = inject(CashAccounts);
  private readonly lookups = inject(Lookups);
  protected readonly lines = new FormArray<TaxLine>([]);
  protected readonly form = new FormGroup({ ...moneyControls(), taxLines: this.lines });
  protected override readonly linesField = 'taxLines';
  protected override readonly lineNoun = 'khoản thuế';
  protected override readonly maxLines = 20;

  protected readonly periodHint = PERIOD_HINT;
  protected readonly period = new FormControl<string | null>(monthStart(vietnamToday(), -1).slice(0, 7), [
    Validators.required,
    validPeriod,
  ]);
  protected readonly cashAccountId = signal<string | null>(null);
  protected readonly total = signal('0');
  protected readonly loading = signal(false);
  protected readonly notes = signal<readonly string[]>([]);
  private readonly asked = new Subject<string>();

  protected readonly columns: readonly MepLineColumn[] = [
    { field: 'taxType', header: 'Loại thuế', kind: 'select', options: TYPES, required: true, width: '16rem' },
    { field: 'period', header: 'Kỳ thuế', kind: 'text', maxLength: 7, required: true, width: '8rem' },
    {
      field: 'accountCode',
      header: 'Tài khoản',
      kind: 'lookup',
      search: this.lookups.accounts('333'),
      resolve: this.lookups.resolveAccount,
    },
    { field: 'amount', header: 'Số nộp', kind: 'decimal', decimal: 'money', required: true, width: '12rem' },
  ];
  protected readonly createLine = (): TaxLine => this.line({ period: textOrNull(this.period.value) });

  constructor() {
    super();
    this.form.controls.cashAccountId.valueChanges
      .pipe(takeUntilDestroyed())
      .subscribe((id) => this.cashAccountId.set(id));
    this.lines.valueChanges.pipe(takeUntilDestroyed()).subscribe(() => {
      this.linesError.set(null);
      this.total.set(sum(this.lines.controls.map(({ controls }) => controls.amount.value ?? '0')));
    });
    this.asked
      .pipe(
        switchMap((period) => {
          this.loading.set(true);
          return new Promise<{ period: string; dues?: TaxDuesView; failure?: string }>((resolve) =>
            taxDues(this.api, period).subscribe({
              next: (dues) => resolve({ period, dues }),
              error: (failure: unknown) => resolve({ period, failure: failureText(failure) }),
            }),
          );
        }),
        takeUntilDestroyed(),
      )
      .subscribe(({ period, dues, failure }) => {
        this.loading.set(false);
        this.notes.set(dues === undefined ? [failure ?? ''] : this.take(period, dues));
      });
    effect(() => {
      const payment = this.payment();
      untracked(() => {
        const { partyName, docDate, description, cashAccountId } = this.form.controls;
        partyName.reset(payment?.payeeName ?? 'Cơ quan thuế');
        docDate.reset(payment?.docDate ?? vietnamToday());
        description.reset(payment?.description ?? null);
        cashAccountId.reset(payment?.cashAccountId ?? null);
        this.lines.clear();
        for (const line of payment?.taxLines ?? []) {
          this.lines.push(this.line(line));
        }
        if (this.lines.length === 0) {
          this.lines.push(this.createLine());
        }
      });
    });
  }

  protected ask(): void {
    this.period.markAsTouched();
    if (this.period.valid) {
      this.asked.next(this.period.value?.trim().toUpperCase() ?? '');
    }
  }

  protected submit(): void {
    if (!this.complete()) {
      return;
    }
    const { cashAccountId, docDate, partyName, description } = this.form.getRawValue();
    this.submitted.emit({
      ...NO_SPECIAL_PART,
      kind: 'TAX',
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
      taxLines: this.lines.getRawValue().map(({ taxType, period, accountCode, amount }) => ({
        taxType: taxType as TaxType,
        period: period?.trim().toUpperCase() ?? '',
        accountCode: textOrNull(accountCode),
        amount: amount ?? '',
      })),
    });
  }

  protected isBlank(line: FormGroup): boolean {
    const { taxType, amount } = (line as TaxLine).getRawValue();
    return taxType === null && amount === null;
  }

  protected override fieldOf(field: string): string {
    return field === 'payeeName' ? 'partyName' : field;
  }

  protected override showErrors(error: ApiError): void {
    super.showErrors(error);
    const amount = error.errors.find(({ field }) => field === 'amount');
    if (amount !== undefined) {
      this.linesError.set(amount.message);
    }
  }

  /** Thêm các khoản còn phải nộp chưa có trong bảng; trả các câu cần nói. */
  private take(period: string, { dues, undeductedVat }: TaxDuesView): string[] {
    const present = new Set(
      this.lines.getRawValue().map((line) => `${accountOf(line.taxType, line.accountCode)}:${line.period ?? ''}`),
    );
    const added = dues.filter(
      ({ availableAmount, accountCode }) =>
        compare(availableAmount, '0') > 0 && !present.has(`${accountCode}:${period}`),
    );
    if (added.length > 0) {
      this.addPasted(
        added.map(({ taxType, accountCode, availableAmount }) =>
          this.line({ taxType, accountCode, period, amount: availableAmount }),
        ),
      );
    }
    const held = dues.filter(({ heldAmount }) => compare(heldAmount, '0') > 0);
    return [
      ...(added.length > 0
        ? [`Đã thêm ${String(added.length)} khoản còn phải nộp tới hết kỳ ${period}. Xem lại từng số trước khi lưu.`]
        : [`Kỳ ${period} không còn khoản nào chưa có trong bảng.`]),
      ...held.map(
        ({ taxType, heldAmount }) =>
          `${TAX_TYPE[taxType].label}: phiếu chi khác đang giữ ${formatVnd(heldAmount)} đồng, đã trừ ra.`,
      ),
      ...(compare(undeductedVat, '0') > 0
        ? [
            `Còn ${formatVnd(undeductedVat)} đồng thuế giá trị gia tăng đầu vào chưa khấu trừ. Khấu trừ trước rồi mới nộp.`,
          ]
        : []),
    ];
  }

  private line(
    from: Partial<{ taxType: string; period: string | null; accountCode: string | null; amount: string }>,
  ): TaxLine {
    const taxType = new FormControl<string | null>(from.taxType ?? null, Validators.required);
    const accountCode = new FormControl<string | null>(from.accountCode ?? null, (control) =>
      validAccount(control, taxType.value),
    );
    const line: TaxLine = new FormGroup({
      taxType,
      period: new FormControl<string | null>(from.period ?? null, [Validators.required, validPeriod]),
      accountCode,
      amount: new FormControl<string | null>(from.amount ?? null, [Validators.required, decimalRange('1', MAX_NUMBER)]),
    });
    taxType.valueChanges.subscribe((type) => {
      if (isTaxType(type ?? undefined)) {
        accountCode.setValue(TAX_TYPE[type as TaxType].account);
      }
    });
    return line;
  }
}

function validPeriod(control: AbstractControl): Record<string, unknown> | null {
  const value: unknown = control.value;
  return typeof value !== 'string' || value.trim() === '' || PERIOD.test(value.trim().toUpperCase())
    ? null
    : { server: `Ghi dạng ${PERIOD_HINT}.` };
}

function validAccount(control: AbstractControl, taxType: string | null): Record<string, unknown> | null {
  const value: unknown = control.value;
  if (typeof value !== 'string' || !isTaxType(taxType ?? undefined)) {
    return null;
  }
  const { account } = TAX_TYPE[taxType as TaxType];
  return value.startsWith(account) ? null : { server: `Phải là ${account} hoặc tài khoản chi tiết của nó.` };
}

function failureText(failure: unknown): string {
  const { code, detail } = toStoreError(failure);
  return code === 'MEP-API-FORBIDDEN'
    ? 'Số còn phải nộp tính trên cả doanh nghiệp, nên bạn cần quyền chi ở toàn doanh nghiệp mới xem được. Bạn vẫn nhập tay được.'
    : `Chưa lấy được số còn phải nộp. ${detail}`;
}
