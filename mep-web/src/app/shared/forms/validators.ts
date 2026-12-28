import type { AbstractControl, ValidationErrors, ValidatorFn } from '@angular/forms';
import { compare, isValidDecimal } from '@shared/decimal/decimal';

/**
 * Độ dài của chữ sau khi cắt khoảng trắng hai đầu, như lõi đếm. `min` từ 1 trở lên là bắt buộc nhập. Lỗi dùng khóa có sẵn của Angular
 * (`required`, `minlength`, `maxlength`) nên `mep-field-error` hiện đúng câu.
 */
export function trimmedLength(min: number, max: number): ValidatorFn {
  return (control: AbstractControl): ValidationErrors | null => {
    const value: unknown = control.value;
    const length = typeof value === 'string' ? value.trim().length : 0;
    if (length === 0) {
      return min > 0 ? { required: true } : null;
    }
    if (length < min) {
      return { minlength: { requiredLength: min, actualLength: length } };
    }
    return length > max ? { maxlength: { requiredLength: max, actualLength: length } } : null;
  };
}

/** Số thập phân dạng chuỗi nằm trong khoảng; ô trống không phải lỗi (dùng thêm `Validators.required`). */
export function decimalRange(min: string, max: string): ValidatorFn {
  return (control: AbstractControl): ValidationErrors | null => {
    const value: unknown = control.value;
    if (typeof value !== 'string' || !isValidDecimal(value)) {
      return null;
    }
    if (compare(value, min) < 0) {
      return { min: { min, actual: value } };
    }
    return compare(value, max) > 0 ? { max: { max, actual: value } } : null;
  };
}

/** Chữ người dùng gõ, cắt khoảng trắng; trống là `null` như lõi chờ. */
export function textOrNull(value: string | null): string | null {
  const text = value?.trim() ?? '';
  return text === '' ? null : text;
}
