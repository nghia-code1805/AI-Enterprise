import { ChangeDetectionStrategy, Component, ElementRef, forwardRef, linkedSignal, viewChild } from '@angular/core';
import { NG_VALIDATORS, NG_VALUE_ACCESSOR, ValidationErrors, Validator } from '@angular/forms';
import { formatViDate } from '@shared/format';
import { ValueInput } from './value-input';

const WRONG_DATE = 'Ngày chưa đúng. Gõ như 28/12/2026';
/** `28/12/2026`, `5-1-2027`, `28.12.26`, hoặc gõ liền `28122026`. */
const PATTERNS = [/^(\d{1,2})[/.\- ](\d{1,2})[/.\- ](\d{4}|\d{2})$/, /^(\d{2})(\d{2})(\d{4}|\d{2})$/];

/** Chữ người dùng gõ thành `yyyy-MM-dd`; `null` khi không phải một ngày có thật. Năm hai chữ số là 20xx. */
export function parseViDate(text: string): string | null {
  for (const pattern of PATTERNS) {
    const match = pattern.exec(text.trim());
    if (match !== null) {
      const [, day = '', month = '', year = ''] = match;
      const iso = `${year.length === 2 ? `20${year}` : year}-${month.padStart(2, '0')}-${day.padStart(2, '0')}`;
      return showDate(iso) === '' ? null : iso;
    }
  }
  return null;
}

function showDate(iso: string | null): string {
  try {
    return iso === null ? '' : formatViDate(iso);
  } catch {
    return '';
  }
}

/**
 * Ô nhập ngày: `<mep-date-input formControlName="docDate" />`. Giá trị của form là `yyyy-MM-dd` như lõi nhận; trống là `null`.
 *
 * Người dùng luôn gõ và thấy ngày/tháng/năm. Không dùng thẳng ô ngày của trình duyệt vì nó hiện theo ngôn ngữ của trình duyệt: máy
 * cài tiếng Anh sẽ hiện tháng trước ngày. Nút lịch mở bảng chọn ngày có sẵn của trình duyệt. Gõ sai thì xử lý như `mep-decimal-input`.
 */
@Component({
  selector: 'mep-date-input',
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: [
    { provide: NG_VALUE_ACCESSOR, useExisting: forwardRef(() => MepDateInput), multi: true },
    { provide: NG_VALIDATORS, useExisting: forwardRef(() => MepDateInput), multi: true },
  ],
  template: `
    <span class="mep-date-input">
      <input
        type="text"
        class="mep-input"
        autocomplete="off"
        placeholder="ngày/tháng/năm"
        [id]="id()"
        [value]="text()"
        [disabled]="disabled()"
        [attr.aria-label]="ariaLabel() ?? null"
        [attr.aria-describedby]="describedBy()"
        [attr.aria-invalid]="invalid() || null"
        [attr.aria-required]="required() || null"
        (input)="onInput($event)"
        (blur)="onBlur()"
      />
      <button
        type="button"
        class="mep-date-button"
        tabindex="-1"
        aria-label="Chọn ngày trên lịch"
        [disabled]="disabled()"
        (click)="openCalendar()"
      >
        <i class="pi pi-calendar" aria-hidden="true"></i>
      </button>
      <input
        #native
        type="date"
        class="mep-date-native"
        tabindex="-1"
        aria-hidden="true"
        [value]="value() ?? ''"
        (change)="onPicked($event)"
      />
    </span>
  `,
  styles: `
    .mep-date-input {
      position: relative;
      display: block;
    }
    .mep-date-input > .mep-input {
      padding-right: 2.5rem;
    }
    .mep-date-button {
      position: absolute;
      inset: 0 0 0 auto;
      width: 2.5rem;
      border: 0;
      background: none;
      color: var(--p-text-muted-color, #64748b);
      cursor: pointer;
    }
    /* Chỉ để trình duyệt neo bảng chọn ngày vào đây; không nhìn thấy và không bấm được. */
    .mep-date-native {
      position: absolute;
      inset: auto 0 0 auto;
      width: 1px;
      height: 1px;
      padding: 0;
      border: 0;
      opacity: 0;
      pointer-events: none;
    }
  `,
})
export class MepDateInput extends ValueInput implements Validator {
  protected readonly text = linkedSignal(() => showDate(this.value()));
  private readonly native = viewChild.required<ElementRef<HTMLInputElement>>('native');
  private wrong = false;
  private revalidate: () => void = () => undefined;

  override writeValue(value: string | null | undefined): void {
    super.writeValue(value);
    this.text.set(showDate(this.value()));
    this.wrong = false;
  }

  validate(): ValidationErrors | null {
    return this.wrong ? { server: WRONG_DATE } : null;
  }

  registerOnValidatorChange(fn: () => void): void {
    this.revalidate = fn;
  }

  protected onInput(event: Event): void {
    const text = (event.target as HTMLInputElement).value;
    this.accept(parseViDate(text), text);
  }

  protected onBlur(): void {
    if (!this.wrong) {
      this.text.set(showDate(this.value()));
    }
    this.touch();
  }

  protected onPicked(event: Event): void {
    const iso = (event.target as HTMLInputElement).value;
    this.accept(iso === '' ? null : iso, showDate(iso === '' ? null : iso));
    this.touch();
  }

  protected openCalendar(): void {
    this.native().nativeElement.showPicker();
  }

  private accept(iso: string | null, text: string): void {
    const wasWrong = this.wrong;
    this.wrong = text.trim() !== '' && iso === null;
    this.emit(iso);
    this.text.set(text);
    if (this.wrong !== wasWrong) {
      this.revalidate();
    }
  }
}
