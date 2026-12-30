import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { ReactiveFormsModule } from '@angular/forms';
import { monthStart, vietnamToday } from '@shared/dates';
import { compare } from '@shared/decimal/decimal';
import { Lookups } from '@shared/lookups';
import { MepDecimalInput, MepField, MepLookup, MepOption, MepRef, MepSelect } from '@ui';
import type { MoveLineForm } from './move-lines';
import { isDeferred } from './move-types';

/** Tháng bắt đầu cho chọn: tháng của phiếu và mười hai tháng sau. */
const MONTHS_AHEAD = 12;

const monthLabel = (date: string): string => `Tháng ${date.slice(5, 7)}/${date.slice(0, 4)}`;

/** Lịch phân bổ của các dòng xuất qua 242: mỗi dòng thành một thẻ chi phí chờ phân bổ khi phiếu được xác nhận. */
@Component({
  selector: 'mep-deferred-lines',
  imports: [ReactiveFormsModule, MepDecimalInput, MepField, MepLookup, MepRef, MepSelect],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @for (line of lines(); track line) {
      <fieldset class="mep-form-block">
        <legend>Phân bổ nhiều tháng: <mep-ref kind="ITEM" [id]="line.controls.itemId.value" /></legend>
        <div class="mep-form-grid">
          <mep-field label="Số tháng phân bổ" required [control]="line.controls.allocationMonths" hint="Từ 2 đến 120.">
            <mep-decimal-input [formControl]="line.controls.allocationMonths" kind="integer" />
          </mep-field>
          <mep-field label="Bắt đầu từ" required [control]="line.controls.allocationStart">
            <mep-select [formControl]="line.controls.allocationStart" [options]="months()" />
          </mep-field>
          <mep-field label="Phân bổ vào tài khoản" required [control]="line.controls.allocationExpenseAccountCode">
            <mep-lookup
              [formControl]="line.controls.allocationExpenseAccountCode"
              placeholder="627, 641 hoặc 642"
              [search]="accounts"
              [resolve]="lookups.resolveAccount"
            />
          </mep-field>
        </div>
      </fieldset>
    }
  `,
  styles: `
    fieldset {
      margin-top: 1rem;
    }
  `,
})
export class DeferredLines {
  readonly lines = input.required<readonly MoveLineForm[]>();
  readonly docDate = input.required<string | null>();

  protected readonly lookups = inject(Lookups);
  protected readonly accounts = this.lookups.accounts('627', '641', '642');
  protected readonly months = computed<readonly MepOption[]>(() => {
    const from = this.docDate() ?? vietnamToday();
    return Array.from({ length: MONTHS_AHEAD + 1 }, (_, offset) => monthStart(from, offset)).map((value) => ({
      value,
      label: monthLabel(value),
    }));
  });
}

/**
 * Kiểm phần chi phí của các dòng xuất dùng chung lúc lưu. Dòng lập từ nguồn được để trống cả tài khoản lẫn bộ phận: lõi ghi theo chứng từ
 * nguồn. Dòng không qua 242 thì bỏ lịch phân bổ còn sót.
 */
export function checkExpenses(lines: readonly MoveLineForm[], docDate: string | null): void {
  for (const { controls } of lines) {
    const { expenseAccountCode, expenseOrgUnitId } = controls;
    const { allocationMonths, allocationStart, allocationExpenseAccountCode } = controls;
    // Lỗi của lần bấm trước đặt bằng tay: kiểm lại từ đầu.
    for (const control of [
      expenseAccountCode,
      expenseOrgUnitId,
      allocationMonths,
      allocationStart,
      allocationExpenseAccountCode,
    ]) {
      control.updateValueAndValidity();
    }
    const followsSource =
      controls.sourceLineId.value !== null && expenseAccountCode.value === null && expenseOrgUnitId.value === null;
    if (!followsSource) {
      for (const control of [expenseAccountCode, expenseOrgUnitId]) {
        if (control.value === null) {
          control.setErrors({ required: true });
        }
      }
    }
    if (!isDeferred(expenseAccountCode.value)) {
      for (const control of [allocationMonths, allocationStart, allocationExpenseAccountCode]) {
        control.reset(null);
      }
      continue;
    }
    for (const control of [allocationMonths, allocationStart, allocationExpenseAccountCode]) {
      if (control.value === null) {
        control.setErrors({ required: true });
      }
    }
    const months = allocationMonths.value;
    if (months !== null && (compare(months, '2') < 0 || compare(months, '120') > 0)) {
      allocationMonths.setErrors({ server: 'Từ 2 đến 120 tháng.' });
    }
    if (allocationStart.value !== null && docDate !== null && allocationStart.value < monthStart(docDate)) {
      allocationStart.setErrors({ server: 'Không trước tháng của ngày phiếu.' });
    }
  }
}
