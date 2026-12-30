import { Directive, signal } from '@angular/core';
import type { FormArray, FormGroup } from '@angular/forms';
import type { ApiError } from '../errors/api-error';
import { EntryForm } from './entry-form';

/** Lõi nhận tối đa chừng này dòng mỗi chứng từ. */
const MAX_LINES = 200;

/** Nền của form có bảng dòng hàng: như `EntryForm`, thêm việc bỏ dòng trống cuối bảng và kiểm đủ dòng. */
@Directive()
export abstract class LinesForm extends EntryForm {
  protected abstract readonly lines: FormArray<FormGroup>;
  protected readonly linesError = signal<string | null>(null);

  /** Dòng người dùng chưa điền gì (thường là dòng cuối, do `Enter` thêm ra). */
  protected abstract isBlank(line: FormGroup): boolean;

  protected override complete(): boolean {
    if (this.busy()) {
      return false;
    }
    for (let row = this.lines.length - 1; row >= 0; row--) {
      if (this.isBlank(this.lines.at(row))) {
        this.lines.removeAt(row);
      }
    }
    this.linesError.set(
      this.lines.length === 0
        ? 'Cần ít nhất một dòng hàng.'
        : this.lines.length > MAX_LINES
          ? `Tối đa ${String(MAX_LINES)} dòng hàng.`
          : null,
    );
    return super.complete() && this.linesError() === null;
  }

  protected override showErrors(error: ApiError): void {
    this.linesError.set(error.errors.find((item) => item.field === 'lines')?.message ?? null);
    super.showErrors(error);
  }
}
