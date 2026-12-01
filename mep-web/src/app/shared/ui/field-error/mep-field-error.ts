import { ChangeDetectionStrategy, Component, computed, effect, input, signal } from '@angular/core';
import type { AbstractControl, ValidationErrors } from '@angular/forms';

const GENERIC = 'Giá trị không hợp lệ';

function text(value: unknown): string {
  return typeof value === 'number' || typeof value === 'string' ? String(value) : '';
}

/** Thông điệp tiếng Việt cho một bộ lỗi của ô; lỗi `server` đứng đầu, rồi các validator thường dùng. */
function messageFor(errors: ValidationErrors): string {
  if ('server' in errors) {
    return typeof errors['server'] === 'string' && errors['server'] !== '' ? errors['server'] : GENERIC;
  }
  if (errors['required']) {
    return 'Bắt buộc nhập';
  }
  if (errors['min']) {
    return `Giá trị tối thiểu là ${text((errors['min'] as { min?: unknown }).min)}`;
  }
  if (errors['max']) {
    return `Giá trị tối đa là ${text((errors['max'] as { max?: unknown }).max)}`;
  }
  if (errors['minlength']) {
    return `Nhập ít nhất ${text((errors['minlength'] as { requiredLength?: unknown }).requiredLength)} ký tự`;
  }
  if (errors['maxlength']) {
    return `Nhập tối đa ${text((errors['maxlength'] as { requiredLength?: unknown }).requiredLength)} ký tự`;
  }
  if (errors['pattern']) {
    return 'Định dạng không hợp lệ';
  }
  if (errors['email']) {
    return 'Email không hợp lệ';
  }
  // Validator tự viết: không lộ tên khóa nội bộ ra màn hình.
  return GENERIC;
}

/**
 * Thông điệp lỗi của một ô form: `<mep-field-error [control]="form.controls.name" />`. Hiện lỗi `server` (do
 * `applyFieldErrors` đặt từ `errors[]` của `MEP-API-VALIDATION`, văn bản thuần) và lỗi của các validator thường dùng
 * bằng tiếng Việt.
 *
 * Chỉ hiện khi ô đã **chạm hoặc đã sửa** (`touched || dirty`), để form mới mở không đỏ cả màn hình; lỗi server luôn đi
 * kèm `markAsTouched` nên hiện ngay. Theo dõi `control.events` (giá trị, trạng thái, chạm, sửa) và đẩy vào một signal,
 * nên cập nhật đúng cả khi zoneless và `OnPush`. Có `role="alert"` để trình đọc màn hình đọc ngay khi lỗi xuất hiện.
 */
@Component({
  selector: 'mep-field-error',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (message(); as text) {
      <div class="mep-field-error" role="alert">{{ text }}</div>
    }
  `,
  styles: `
    .mep-field-error {
      color: var(--p-red-600, #dc2626);
      font-size: 0.875rem;
      margin-top: 0.25rem;
    }
  `,
})
export class MepFieldError {
  readonly control = input<AbstractControl | null | undefined>();

  /** Tăng mỗi khi ô phát sự kiện: `touched`, `errors` không phải signal nên cần nhịp này để `message` tính lại. */
  private readonly tick = signal(0);

  protected readonly message = computed<string | null>(() => {
    this.tick();
    const control = this.control();
    if (!control || !(control.touched || control.dirty) || control.errors === null) {
      return null;
    }
    return messageFor(control.errors);
  });

  constructor() {
    effect((onCleanup) => {
      const control = this.control();
      if (!control) {
        return;
      }
      const subscription = control.events.subscribe(() => this.tick.update((value) => value + 1));
      onCleanup(() => subscription.unsubscribe());
    });
  }
}
