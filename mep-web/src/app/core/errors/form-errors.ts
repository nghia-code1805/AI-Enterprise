import { AbstractControl, FormArray, FormGroup } from '@angular/forms';
import type { FieldViolation } from '@api/generated';
import { ApiError } from './api-error';

/** `a`, `a.b`, `lines[0].quantity`, `a[0][1]`: tên theo kiểu định danh JavaScript, chỉ số là số tự nhiên. */
const PATH_PATTERN = /^[A-Za-z_$][\w$]*(\[\d+\]|\.[A-Za-z_$][\w$]*)*$/;
const TOKEN_PATTERN = /([A-Za-z_$][\w$]*)|\[(\d+)\]/g;

/** Tên thuộc tính là chuỗi; chỉ số mảng là `{ index }` giữ nguyên dạng chuỗi chữ số (không ép sang số). */
type Step = string | { index: string };

function parsePath(path: string): Step[] | null {
  if (!PATH_PATTERN.test(path)) {
    return null;
  }
  const tokens: Step[] = [];
  for (const match of path.matchAll(TOKEN_PATTERN)) {
    tokens.push(match[2] === undefined ? (match[1] as string) : { index: match[2] });
  }
  return tokens;
}

/** Tìm ô theo đường dẫn; không dùng `form.get` để tên như `constructor` không đi vào prototype. */
function findControl(root: AbstractControl, tokens: readonly Step[]): AbstractControl | null {
  let current: AbstractControl | null = root;
  for (const token of tokens) {
    if (current instanceof FormArray && typeof token === 'object') {
      current = current.controls.find((_control, position) => String(position) === token.index) ?? null;
    } else if (current instanceof FormGroup && typeof token === 'string' && Object.hasOwn(current.controls, token)) {
      current = current.controls[token] as AbstractControl;
    } else {
      return null;
    }
    if (current === null) {
      return null;
    }
  }
  return current === root ? null : current;
}

/**
 * Đưa `errors[]` của `MEP-API-VALIDATION` vào các ô của form: ô khớp đường dẫn (`customerId`, `lines[0].quantity`)
 * nhận lỗi `{ server: message }` (nhiều lỗi cùng ô gộp bằng `; `) và được đánh dấu đã chạm để hiện ngay. Trả về các
 * lỗi **không** khớp ô nào để nơi gọi hiện ở tóm tắt.
 *
 * Lỗi này tự mất ở lần kiểm tra kế tiếp của ô (Angular chạy lại validator khi giá trị đổi và ghi đè `errors`), nên
 * không cần dọn tay.
 */
export function applyFieldErrors(form: AbstractControl, error: Pick<ApiError, 'errors'>): FieldViolation[] {
  const unmatched: FieldViolation[] = [];
  const byControl = new Map<AbstractControl, string[]>();
  for (const violation of error.errors) {
    const tokens = parsePath(violation.field);
    const control = tokens === null ? null : findControl(form, tokens);
    if (control === null) {
      unmatched.push(violation);
    } else {
      byControl.set(control, [...(byControl.get(control) ?? []), violation.message]);
    }
  }
  for (const [control, messages] of byControl) {
    control.setErrors({ server: messages.join('; ') });
    control.markAsTouched();
  }
  return unmatched;
}
