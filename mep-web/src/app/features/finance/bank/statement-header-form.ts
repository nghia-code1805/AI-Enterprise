import { ChangeDetectionStrategy, Component, computed, effect, input, output, untracked } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { BankStatementFilePreview } from '@api/generated';
import { MAX_NUMBER } from '@core/documents';
import { EntryForm } from '@core/forms';
import { monthEnd, monthStart } from '@shared/dates';
import { decimalRange, trimmedLength } from '@shared/forms';
import { MepDateInput, MepDecimalInput, MepField, MepTextInput } from '@ui';
import type { FileHeader } from './bank-statement.store';

/** Thông tin của sao kê không có trong tệp: số sao kê, kỳ, và số dư khi mẫu tệp không có cột số dư. */
@Component({
  selector: 'mep-statement-header-form',
  imports: [ReactiveFormsModule, MepDateInput, MepDecimalInput, MepField, MepTextInput],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <div class="mep-form-grid">
        <mep-field label="Số sao kê" required [control]="form.controls.statementNo" hint="Mỗi tài khoản không trùng số">
          <mep-text-input [formControl]="form.controls.statementNo" [maxLength]="50" />
        </mep-field>
        <mep-field label="Từ ngày" required [control]="form.controls.periodFrom">
          <mep-date-input [formControl]="form.controls.periodFrom" />
        </mep-field>
        <mep-field
          label="Đến ngày"
          required
          [control]="form.controls.periodTo"
          hint="Mọi giao dịch của tệp phải nằm trong kỳ"
        >
          <mep-date-input [formControl]="form.controls.periodTo" />
        </mep-field>
        @if (needsBalances()) {
          <mep-field label="Số dư đầu kỳ" required [control]="form.controls.openingBalance">
            <mep-decimal-input [formControl]="form.controls.openingBalance" kind="money" />
          </mep-field>
          <mep-field label="Số dư cuối kỳ" required [control]="form.controls.closingBalance">
            <mep-decimal-input [formControl]="form.controls.closingBalance" kind="money" />
          </mep-field>
        }
      </div>
      <div class="mep-form-actions">
        <button type="submit" class="mep-button" [disabled]="busy()">{{ busy() ? 'Đang nạp…' : 'Nạp sao kê' }}</button>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="busy()" (click)="cancelled.emit()">
          Hủy bỏ
        </button>
      </div>
    </form>
  `,
})
export class StatementHeaderForm extends EntryForm {
  readonly preview = input.required<BankStatementFilePreview>();
  /** Mã quỹ, để gợi ý số sao kê. */
  readonly accountCode = input.required<string>();
  readonly submitted = output<FileHeader>();

  protected readonly form = new FormGroup({
    statementNo: new FormControl<string | null>(null, trimmedLength(1, 50)),
    periodFrom: new FormControl<string | null>(null, Validators.required),
    periodTo: new FormControl<string | null>(null, Validators.required),
    openingBalance: new FormControl<string | null>(null),
    closingBalance: new FormControl<string | null>(null),
  });
  protected readonly needsBalances = computed(() => this.preview().openingBalance === null);

  constructor() {
    super();
    effect(() => {
      const { lines } = this.preview();
      untracked(() => this.suggest(lines[0]?.txDate));
    });
  }

  protected submit(): void {
    if (this.complete()) {
      const { statementNo, periodFrom, periodTo, openingBalance, closingBalance } = this.form.getRawValue();
      const typed = this.needsBalances();
      this.submitted.emit({
        statementNo: statementNo?.trim() ?? '',
        periodFrom: periodFrom ?? '',
        periodTo: periodTo ?? '',
        openingBalance: typed ? openingBalance : null,
        closingBalance: typed ? closingBalance : null,
      });
    }
  }

  /** Sao kê thường lấy theo tháng: gợi ý tháng của giao dịch đầu tiên. Ô đã gõ thì giữ. */
  private suggest(day: string | undefined): void {
    const { statementNo, periodFrom, periodTo, openingBalance, closingBalance } = this.form.controls;
    const balance = this.needsBalances() ? [Validators.required, decimalRange(`-${MAX_NUMBER}`, MAX_NUMBER)] : [];
    for (const control of [openingBalance, closingBalance]) {
      control.setValidators(balance);
      control.updateValueAndValidity();
    }
    if (day === undefined) {
      return;
    }
    const from = monthStart(day);
    for (const [control, value] of [
      [statementNo, `${this.accountCode()}-${from.slice(5, 7)}/${from.slice(0, 4)}`],
      [periodFrom, from],
      [periodTo, monthEnd(day)],
    ] as const) {
      if (control.pristine) {
        control.setValue(value);
      }
    }
  }
}
