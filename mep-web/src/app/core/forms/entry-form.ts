import { DestroyRef, Directive, effect, ElementRef, inject, Injector, input, output, untracked } from '@angular/core';
import type { FormGroup } from '@angular/forms';
import type { ApiError } from '../errors/api-error';
import { SessionStore } from '../session';
import { focusFirstError, showFormErrors } from './form-errors';
import { UnsavedChanges } from './unsaved-changes';

/** Phần của lỗi lõi mà form dùng. */
export type Refusal = Pick<ApiError, 'code' | 'detail' | 'errors'>;

/**
 * Nền của form nhập trong một trang chi tiết: góp vào "thay đổi chưa lưu", đưa lỗi của lõi vào đúng ô và con trỏ tới ô sai đầu tiên. Lớp con
 * khai `form` và tự phát nội dung sau khi `complete()` trả `true`. Form có bảng dòng hàng thì kế thừa `LinesForm`.
 */
@Directive()
export abstract class EntryForm {
  readonly busy = input(false);
  /** Lỗi của lần lưu gần nhất, để đưa vào từng ô. */
  readonly error = input<ApiError | null>(null);
  readonly cancelled = output();

  protected abstract readonly form: FormGroup;
  /** Mã lỗi nói về một ô mà không kèm `errors[]`. */
  protected readonly fieldOfCode: Readonly<Record<string, string>> = {};

  private readonly session = inject(SessionStore);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly injector = inject(Injector);

  constructor() {
    inject(UnsavedChanges).track(() => this.form.dirty, inject(DestroyRef));
    effect(() => {
      const error = this.error();
      if (error !== null) {
        untracked(() => this.showErrors(error));
      }
    });
  }

  /** Nội dung đã nằm ở lõi: rời trang không còn phải hỏi. */
  markSaved(): void {
    this.form.markAsPristine();
  }

  /** Gửi được chưa: hiện mọi lỗi, đưa con trỏ tới ô sai. */
  protected complete(): boolean {
    if (this.busy()) {
      return false;
    }
    this.form.markAllAsTouched();
    if (this.form.invalid) {
      this.focusError();
      return false;
    }
    return true;
  }

  /** Đường dẫn ô trên form của một lỗi lõi trả về, khi thân gửi đi không xếp y như form (chỉ gửi các dòng được chọn). */
  protected fieldOf(field: string): string {
    return field;
  }

  protected showErrors(error: Refusal): void {
    const errors = error.errors.map((item) => ({ ...item, field: this.fieldOf(item.field) }));
    showFormErrors(this.form, { code: error.code, detail: error.detail, errors }, this.fieldOfCode);
    this.focusError();
  }

  protected focusError(): void {
    focusFirstError(this.host, this.injector);
  }

  /** Người chỉ có quyền này ở đúng một đơn vị thì điền sẵn đơn vị đó. */
  protected ownUnit(permission: string): string | null {
    const grants = this.session.me()?.grants.filter((grant) => grant.permission === permission) ?? [];
    const units = new Set(grants.map((grant) => grant.orgUnitId));
    const [only = null] = units;
    return units.size === 1 ? only : null;
  }
}
