import { ChangeDetectionStrategy, Component, computed, forwardRef, input, linkedSignal } from '@angular/core';
import { NG_VALIDATORS, NG_VALUE_ACCESSOR, ValidationErrors, Validator } from '@angular/forms';
import { isValidDecimal, parseViDecimalInput } from '@shared/decimal/decimal';
import { formatFactor, formatQuantity, formatUnitPrice, formatVnd } from '@shared/format';
import { ValueInput } from './value-input';

/** `money`: VND, không số lẻ. `quantity`, `unitPrice`: tối đa 4 số lẻ. `percent`: tối đa 4 số lẻ. `integer`: số nguyên. `factor`: hệ số quy đổi, tối đa 6 số lẻ. */
export type MepDecimalKind = 'money' | 'quantity' | 'unitPrice' | 'percent' | 'integer' | 'factor';

const KINDS: Readonly<Record<MepDecimalKind, { scale: number; format: (value: string) => string }>> = {
  money: { scale: 0, format: formatVnd },
  quantity: { scale: 4, format: formatQuantity },
  unitPrice: { scale: 4, format: formatUnitPrice },
  percent: { scale: 4, format: formatQuantity },
  integer: { scale: 0, format: formatVnd },
  factor: { scale: 6, format: formatFactor },
};

const NOT_A_NUMBER = 'Số chưa đúng. Gõ như 1.250,5';
const NOT_AN_INTEGER = 'Số chưa đúng. Gõ số nguyên, như 1.250';

/**
 * Ô nhập tiền, số lượng, đơn giá, phần trăm: `<mep-decimal-input formControlName="quantity" kind="quantity" />`. Giá trị của form là
 * chuỗi thập phân của lõi (`"1250.5"`), không bao giờ là số JavaScript; trống là `null`.
 *
 * Người dùng gõ kiểu Việt Nam (`1.250,5`). Trong lúc gõ thì để nguyên chữ, rời ô mới viết lại cho có dấu nhóm nghìn. Gõ sai (`12.5`,
 * `abc`, quá nhiều số lẻ) thì **không đoán**: chữ vẫn nằm trong ô, form nhận lỗi và giá trị là `null`, nên không thể lưu nhầm số cũ.
 */
@Component({
  selector: 'mep-decimal-input',
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: [
    { provide: NG_VALUE_ACCESSOR, useExisting: forwardRef(() => MepDecimalInput), multi: true },
    { provide: NG_VALIDATORS, useExisting: forwardRef(() => MepDecimalInput), multi: true },
  ],
  template: `
    <input
      type="text"
      class="mep-input mep-input-numeric"
      autocomplete="off"
      [attr.inputmode]="scale() === 0 ? 'numeric' : 'decimal'"
      [id]="id()"
      [value]="text()"
      [disabled]="disabled()"
      [attr.placeholder]="placeholder() ?? null"
      [attr.aria-label]="ariaLabel() ?? null"
      [attr.aria-describedby]="describedBy()"
      [attr.aria-invalid]="invalid() || null"
      [attr.aria-required]="required() || null"
      (input)="onInput($event)"
      (blur)="onBlur()"
    />
  `,
})
export class MepDecimalInput extends ValueInput implements Validator {
  readonly kind = input<MepDecimalKind>('quantity');
  readonly placeholder = input<string>();

  protected readonly scale = computed(() => KINDS[this.kind()].scale);
  /** Chữ trong ô: theo giá trị khi giá trị đổi từ ngoài, theo người gõ trong lúc gõ. */
  protected readonly text = linkedSignal(() => this.display(this.value()));
  private wrong = false;
  private revalidate: () => void = () => undefined;

  override writeValue(value: string | null | undefined): void {
    super.writeValue(value);
    // Ghi lại đúng giá trị cũ thì `linkedSignal` không tính lại, mà trong ô có thể đang là chữ sai.
    this.text.set(this.display(this.value()));
    this.wrong = false;
  }

  validate(): ValidationErrors | null {
    return this.wrong ? { server: this.scale() === 0 ? NOT_AN_INTEGER : NOT_A_NUMBER } : null;
  }

  registerOnValidatorChange(fn: () => void): void {
    this.revalidate = fn;
  }

  protected onInput(event: Event): void {
    const text = (event.target as HTMLInputElement).value;
    const parsed = this.parse(text);
    const wasWrong = this.wrong;
    this.wrong = text.trim() !== '' && parsed === null;
    this.emit(parsed);
    this.text.set(text);
    if (this.wrong !== wasWrong) {
      this.revalidate();
    }
  }

  protected onBlur(): void {
    if (!this.wrong) {
      this.text.set(this.display(this.value()));
    }
    this.touch();
  }

  private parse(text: string): string | null {
    const parsed = parseViDecimalInput(text);
    const fraction = parsed?.split('.')[1] ?? '';
    return fraction.length > this.scale() ? null : parsed;
  }

  private display(value: string | null): string {
    return value !== null && isValidDecimal(value) ? KINDS[this.kind()].format(value) : '';
  }
}
