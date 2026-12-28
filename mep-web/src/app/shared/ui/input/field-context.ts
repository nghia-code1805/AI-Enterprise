import { InjectionToken, Signal } from '@angular/core';

/** Điều `mep-field` nói cho ô nhập nằm trong nó, để nhãn, lời nhắc và lỗi gắn đúng ô mà màn hình không phải tự đặt `id`. */
export interface FieldContext {
  readonly inputId: string;
  /** Các `id` cho `aria-describedby` (lời nhắc, lỗi), hoặc `null`. */
  readonly describedBy: Signal<string | null>;
  readonly invalid: Signal<boolean>;
  readonly required: Signal<boolean>;
}

export const FIELD_CONTEXT = new InjectionToken<FieldContext>('FIELD_CONTEXT');
