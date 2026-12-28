import { ChangeDetectionStrategy, Component, computed, forwardRef, input } from '@angular/core';
import { NG_VALUE_ACCESSOR } from '@angular/forms';
import { ValueInput } from './value-input';

/** Một lựa chọn của `mep-select`. */
export interface MepOption {
  value: string;
  label: string;
}

/**
 * Danh sách chọn ngắn, cố định: `<mep-select formControlName="status" [options]="statuses" emptyLabel="Mọi trạng thái" />`. Dùng ô chọn
 * của trình duyệt nên bàn phím, điện thoại và trình đọc màn hình đều đúng sẵn. Danh sách dài hoặc nằm ở lõi thì dùng `mep-lookup`.
 * Không có `emptyLabel` thì khi chưa chọn hiện "Chọn…", và đã chọn rồi thì không bỏ chọn được.
 */
@Component({
  selector: 'mep-select',
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: [{ provide: NG_VALUE_ACCESSOR, useExisting: forwardRef(() => MepSelect), multi: true }],
  template: `
    <select
      class="mep-input"
      [id]="id()"
      [disabled]="disabled()"
      [attr.aria-label]="ariaLabel() ?? null"
      [attr.aria-describedby]="describedBy()"
      [attr.aria-invalid]="invalid() || null"
      [attr.aria-required]="required() || null"
      (change)="onSelect($event)"
      (blur)="touch()"
    >
      @if (emptyLabel(); as label) {
        <option value="" [selected]="value() === null">{{ label }}</option>
      } @else if (value() === null) {
        <option value="" [selected]="true" disabled>Chọn…</option>
      }
      @if (unknown(); as text) {
        <option [value]="text" [selected]="true">{{ text }}</option>
      }
      @for (option of options(); track option.value) {
        <option [value]="option.value" [selected]="option.value === value()">{{ option.label }}</option>
      }
    </select>
  `,
})
export class MepSelect extends ValueInput {
  readonly options = input.required<readonly MepOption[]>();
  /** Chữ của lựa chọn trống; không có thì không cho để trống. */
  readonly emptyLabel = input<string>();

  /** Giá trị của form không có trong danh sách (lõi mới hơn giao diện): hiện nguyên văn, không lặng lẽ chọn dòng đầu. */
  protected readonly unknown = computed(() => {
    const value = this.value();
    return value !== null && !this.options().some((option) => option.value === value) ? value : null;
  });

  protected onSelect(event: Event): void {
    const value = (event.target as HTMLSelectElement).value;
    this.emit(value === '' ? null : value);
  }
}
