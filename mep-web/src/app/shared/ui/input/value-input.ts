import { computed, Directive, inject, input, signal } from '@angular/core';
import type { ControlValueAccessor } from '@angular/forms';
import { FIELD_CONTEXT } from './field-context';

/**
 * Phần chung của các ô nhập `mep-*`: là `ControlValueAccessor` giữ một chuỗi (hoặc `null` khi trống), và nối ô với `mep-field` bao
 * quanh. Lớp con dựng phần tử nhập, gắn `id()`, `describedBy()`, `invalid()`, rồi gọi `emit` khi người dùng đổi giá trị.
 */
@Directive()
export abstract class ValueInput implements ControlValueAccessor {
  /** `id` của phần tử nhập khi ô không nằm trong `mep-field`. */
  readonly inputId = input<string>();
  /** Nhãn cho trình đọc màn hình khi không có `<label>` (ô trong bảng). */
  readonly ariaLabel = input<string>();

  private readonly field = inject(FIELD_CONTEXT, { optional: true });
  protected readonly id = computed(() => this.inputId() ?? this.field?.inputId ?? null);
  protected readonly describedBy = computed(() => this.field?.describedBy() ?? null);
  protected readonly invalid = computed(() => this.field?.invalid() ?? false);
  protected readonly required = computed(() => this.field?.required() ?? false);
  protected readonly disabled = signal(false);
  /** Giá trị của form. */
  protected readonly value = signal<string | null>(null);

  private onChange: (value: string | null) => void = () => undefined;
  private onTouched: () => void = () => undefined;

  writeValue(value: string | null | undefined): void {
    this.value.set(value === undefined || value === '' ? null : value);
  }

  registerOnChange(fn: (value: string | null) => void): void {
    this.onChange = fn;
  }

  registerOnTouched(fn: () => void): void {
    this.onTouched = fn;
  }

  setDisabledState(disabled: boolean): void {
    this.disabled.set(disabled);
  }

  /** Người dùng đổi giá trị: báo form khi khác giá trị đang có. */
  protected emit(value: string | null): void {
    if (value !== this.value()) {
      this.value.set(value);
      this.onChange(value);
    }
  }

  protected touch(): void {
    this.onTouched();
  }
}
