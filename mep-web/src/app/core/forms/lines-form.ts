import { Directive, signal } from '@angular/core';
import type { FormArray, FormGroup } from '@angular/forms';
import type { ApiError } from '../errors/api-error';
import { EntryForm } from './entry-form';

/** Nền của form có bảng dòng hàng: như `EntryForm`, thêm việc bỏ dòng trống cuối bảng và kiểm đủ dòng. */
@Directive()
export abstract class LinesForm extends EntryForm {
  protected abstract readonly lines: FormArray<FormGroup>;
  protected readonly linesError = signal<string | null>(null);
  /** Tên của bảng dòng trong thân gửi lõi, để nhận lỗi nói về cả bảng. */
  protected readonly linesField: string = 'lines';
  /** Cách gọi một dòng trong câu báo lỗi. */
  protected readonly lineNoun: string = 'dòng hàng';
  /** Lõi nhận tối đa chừng này dòng. */
  protected readonly maxLines: number = 200;

  /** Dòng người dùng chưa điền gì (thường là dòng cuối, do `Enter` thêm ra). */
  protected abstract isBlank(line: FormGroup): boolean;

  /** Thêm các dòng dán từ bảng tính vào cuối bảng, thay cho các dòng còn trống. Một lần cho cả bảng: mỗi lần `push` là một lần vẽ lại. */
  protected addPasted(lines: FormGroup[]): void {
    this.dropBlankLines();
    this.lines.push(lines);
    this.lines.markAsDirty();
    this.linesError.set(null);
  }

  private dropBlankLines(): void {
    for (let row = this.lines.length - 1; row >= 0; row--) {
      if (this.isBlank(this.lines.at(row))) {
        this.lines.removeAt(row);
      }
    }
  }

  protected override complete(): boolean {
    if (this.busy()) {
      return false;
    }
    this.dropBlankLines();
    this.linesError.set(
      this.lines.length === 0
        ? `Cần ít nhất một ${this.lineNoun}.`
        : this.lines.length > this.maxLines
          ? `Tối đa ${String(this.maxLines)} ${this.lineNoun}.`
          : null,
    );
    return super.complete() && this.linesError() === null;
  }

  protected override showErrors(error: ApiError): void {
    this.linesError.set(error.errors.find((item) => item.field === this.linesField)?.message ?? null);
    super.showErrors(error);
  }
}
