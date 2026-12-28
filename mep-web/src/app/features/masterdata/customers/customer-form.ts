import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  ElementRef,
  inject,
  Injector,
  input,
  numberAttribute,
  output,
  untracked,
} from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { CustomerUpdateRequest, CustomerView } from '@api/generated';
import { ApiError, applyFieldErrors } from '@core/errors';
import { UnsavedChanges } from '@core/forms';
import { decimalRange, textOrNull, trimmedLength } from '@shared/forms';
import { MepDecimalInput, MepField, MepTextInput } from '@ui';

/** `10 chữ số` hoặc `10 chữ số - 3 chữ số`, như `PartnerFields.TAX_CODE_PATTERN` của lõi. */
export const TAX_CODE_PATTERN = /^\s*\d{10}(-\d{3})?\s*$/;
export const TAX_CODE_HINT = '10 chữ số, hoặc 10 chữ số, gạch ngang, 3 chữ số. Trống là khách không có mã số thuế.';

/** Mã lỗi nói về đúng một ô: hiện ở ô đó, bên cạnh thông báo chung. */
const FIELD_OF_CODE: Readonly<Record<string, 'code' | 'taxCode'>> = {
  'MEP-MD-CODE-TAKEN': 'code',
  'MEP-MD-TAX-CODE-TAKEN': 'taxCode',
};

/** Nội dung form; `code` chỉ có khi thêm mới. */
export interface CustomerFormValue extends CustomerUpdateRequest {
  code: string;
}

/**
 * Form thông tin chung của khách hàng, dùng cho cả thêm mới (`customer` là `null`) và sửa. Đã duyệt thì tên và mã số thuế khóa lại:
 * muốn đổi phải lập đề nghị ở thẻ "Đổi tên, mã số thuế" (ADR 0069).
 */
@Component({
  selector: 'mep-customer-form',
  imports: [ReactiveFormsModule, MepDecimalInput, MepField, MepTextInput],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <div class="mep-form-grid">
        @if (customer() === null) {
          <mep-field
            label="Mã khách hàng"
            required
            [control]="form.controls.code"
            hint="Chữ không dấu, số, dấu chấm, gạch. Không đổi được sau khi lưu."
          >
            <mep-text-input formControlName="code" [maxLength]="50" />
          </mep-field>
        }
        <mep-field label="Tên" required [control]="form.controls.name">
          <mep-text-input formControlName="name" [maxLength]="200" />
        </mep-field>
        <mep-field label="Mã số thuế" [control]="form.controls.taxCode" [hint]="locked() ? undefined : taxHint">
          <mep-text-input formControlName="taxCode" [maxLength]="20" />
        </mep-field>
        <mep-field
          label="Số ngày được nợ"
          required
          [control]="form.controls.paymentTermDays"
          hint="0 là thanh toán ngay."
        >
          <mep-decimal-input formControlName="paymentTermDays" kind="integer" />
        </mep-field>
        <mep-field class="mep-form-wide" label="Địa chỉ" [control]="form.controls.address">
          <mep-text-input formControlName="address" [maxLength]="500" [rows]="2" />
        </mep-field>
      </div>
      @if (locked()) {
        <p class="mep-note">
          Khách hàng đã được duyệt nên tên và mã số thuế không sửa thẳng được. Hãy lập đề nghị ở thẻ “Đổi tên, mã số
          thuế”.
        </p>
      }
      <div class="mep-form-actions">
        <button type="submit" class="mep-button" [disabled]="busy()">{{ busy() ? 'Đang lưu…' : 'Lưu' }}</button>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="busy()" (click)="cancelled.emit()">
          Hủy bỏ
        </button>
      </div>
    </form>
  `,
})
export class CustomerForm {
  /** Khách hàng đang sửa; `null` là thêm mới. */
  readonly customer = input<CustomerView | null>(null);
  readonly busy = input(false);
  /** Lỗi của lần lưu gần nhất, để đưa vào từng ô. */
  readonly error = input<ApiError | null>(null);

  readonly submitted = output<CustomerFormValue>();
  readonly cancelled = output();

  protected readonly taxHint = TAX_CODE_HINT;
  protected readonly locked = computed(() => {
    const customer = this.customer();
    return customer !== null && customer.status !== 'DRAFT';
  });

  protected readonly form = new FormGroup({
    code: new FormControl<string | null>(null, [
      trimmedLength(1, 50),
      Validators.pattern(/^[A-Za-z0-9][A-Za-z0-9._-]*$/),
    ]),
    name: new FormControl<string | null>(null, trimmedLength(1, 200)),
    taxCode: new FormControl<string | null>(null, Validators.pattern(TAX_CODE_PATTERN)),
    address: new FormControl<string | null>(null, trimmedLength(0, 500)),
    paymentTermDays: new FormControl<string | null>('0', [Validators.required, decimalRange('0', '365')]),
  });

  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly injector = inject(Injector);

  constructor() {
    inject(UnsavedChanges).track(() => this.form.dirty, inject(DestroyRef));
    // Bản ghi chỉ đổi trong lúc sửa khi người dùng vừa lưu hoặc chọn tải lại (xem `withRecord`), nên chép lại là đúng.
    effect(() => {
      const customer = this.customer();
      untracked(() => this.fill(customer));
    });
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

  protected submit(): void {
    if (this.busy()) {
      return;
    }
    this.form.markAllAsTouched();
    if (this.form.invalid) {
      this.focusFirstError();
      return;
    }
    const value = this.form.getRawValue();
    this.submitted.emit({
      code: value.code?.trim() ?? '',
      name: value.name?.trim() ?? '',
      taxCode: textOrNull(value.taxCode),
      address: textOrNull(value.address),
      paymentTermDays: numberAttribute(value.paymentTermDays),
    });
  }

  private fill(customer: CustomerView | null): void {
    if (customer === null) {
      return;
    }
    this.form.reset({
      code: customer.code,
      name: customer.name,
      taxCode: customer.taxCode,
      address: customer.address,
      paymentTermDays: String(customer.paymentTermDays),
    });
    for (const control of [this.form.controls.name, this.form.controls.taxCode]) {
      if (this.locked()) {
        control.disable();
      } else {
        control.enable();
      }
    }
  }

  private showErrors(error: ApiError): void {
    applyFieldErrors(this.form, error);
    const field = FIELD_OF_CODE[error.code];
    if (field !== undefined) {
      this.form.controls[field].setErrors({ server: error.detail });
      this.form.controls[field].markAsTouched();
    }
    this.focusFirstError();
  }

  private focusFirstError(): void {
    afterNextRender(() => this.host.querySelector<HTMLElement>('[aria-invalid=true]')?.focus(), {
      injector: this.injector,
    });
  }
}
