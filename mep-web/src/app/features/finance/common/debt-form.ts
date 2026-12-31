import { Directive, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, Validators } from '@angular/forms';
import { MAX_NUMBER } from '@core/documents';
import { EntryForm } from '@core/forms';
import type { ApiError } from '@core/errors';
import { compare } from '@shared/decimal/decimal';
import { decimalRange } from '@shared/forms';
import { DebtLines, filledAmount } from './debt-lines';

/**
 * Nền của form thu, chi với một đối tác: số tiền và các khoản nợ được đóng đi cùng nhau. Chưa gõ số tiền thì nó tự bằng tổng các khoản đã
 * tích; đã gõ thì tích khoản nào chỉ điền tối đa phần còn lại, và phần thừa là tiền trả trước. Lớp con cấp `DebtLines` ở `providers`.
 */
@Directive()
export abstract class DebtForm extends EntryForm {
  protected readonly debts = inject(DebtLines);
  protected readonly amount = new FormControl<string | null>(null, [
    Validators.required,
    decimalRange('1', MAX_NUMBER),
  ]);
  /** Số tiền đang có trên form. */
  protected readonly shownAmount = signal<string | null>(null);
  protected readonly linesError = signal<string | null>(null);
  private following = true;

  constructor() {
    super();
    this.debts.fill = (available) =>
      filledAmount(available, this.following ? null : this.amount.value, this.debts.allocated());
    this.debts.array.valueChanges.pipe(takeUntilDestroyed()).subscribe(() => {
      this.linesError.set(null);
      if (this.following && this.debts.debts() !== null) {
        this.showSum();
      }
    });
    this.amount.valueChanges.pipe(takeUntilDestroyed()).subscribe((value) => {
      this.following = value === null;
      this.shownAmount.set(value);
    });
  }

  /** Gọi sau khi đổ dữ liệu vào form. Số tiền đã lưu bằng đúng tổng các khoản thì vẫn đi theo các khoản. */
  protected startAmount(saved: string | null, allocated: string): void {
    this.amount.reset(saved, { emitEvent: false });
    this.shownAmount.set(saved);
    this.following = saved === null || compare(saved, allocated) === 0;
    this.linesError.set(null);
  }

  /** Các khoản đã chọn không vượt số tiền, và có khoản khi phiếu đòi (`needsLine`). */
  protected settled(needsLine: boolean): boolean {
    const complete = this.complete();
    if (needsLine && this.debts.toRequest().length === 0) {
      this.linesError.set('Chọn ít nhất một khoản.');
      return false;
    }
    return complete && compare(this.amount.value ?? '0', this.debts.allocated()) >= 0;
  }

  protected override fieldOf(field: string): string {
    return this.debts.fieldOf(field);
  }

  protected override showErrors(error: ApiError): void {
    this.linesError.set(error.errors.find(({ field }) => field === 'lines')?.message ?? null);
    super.showErrors(error);
  }

  private showSum(): void {
    const total = this.debts.allocated();
    const value = compare(total, '0') === 0 ? null : total;
    this.amount.setValue(value, { emitEvent: false });
    this.shownAmount.set(value);
  }
}
