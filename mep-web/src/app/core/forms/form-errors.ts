import { afterNextRender, Injector } from '@angular/core';
import { FormGroup } from '@angular/forms';
import { ApiError } from '../errors/api-error';
import { applyFieldErrors } from '../errors/form-errors';

/** Đưa con trỏ tới ô sai đầu tiên, sau khi lỗi đã hiện. */
export function focusFirstError(host: HTMLElement, injector: Injector): void {
  afterNextRender(() => host.querySelector<HTMLElement>('[aria-invalid=true]')?.focus(), { injector });
}

/**
 * Hiện lỗi của lần lưu ở đúng ô. `fieldOfCode` dành cho mã lỗi nói về một ô mà không kèm `errors[]` (`MEP-MD-CODE-TAKEN` là ô mã).
 */
export function showFormErrors(
  form: FormGroup,
  error: Pick<ApiError, 'code' | 'detail' | 'errors'>,
  fieldOfCode: Readonly<Record<string, string>>,
): void {
  applyFieldErrors(form, error);
  const field = fieldOfCode[error.code];
  const control = field === undefined ? null : form.get(field);
  if (control !== null && control.enabled) {
    control.setErrors({ server: error.detail });
    control.markAsTouched();
  }
}
