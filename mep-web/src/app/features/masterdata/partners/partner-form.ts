import {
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
import type { SupplierUpdateRequest } from '@api/generated';
import { ApiError } from '@core/errors';
import { focusFirstError, showFormErrors, UnsavedChanges } from '@core/forms';
import { decimalRange, textOrNull, trimmedLength } from '@shared/forms';
import { MepDecimalInput, MepField, MepOption, MepSelect, MepTextInput } from '@ui';
import { CODE_HINT, CODE_PATTERN, TAX_CODE_HINT, TAX_CODE_PATTERN } from '../common/codes';
import { RATINGS } from './partner-status';
import { PARTNER, PartnerView } from './partner';

/** Mã lỗi nói về đúng một ô: hiện ở ô đó, bên cạnh thông báo chung. */
const FIELD_OF_CODE: Readonly<Record<string, string>> = {
  'MEP-MD-CODE-TAKEN': 'code',
  'MEP-MD-TAX-CODE-TAKEN': 'taxCode',
};

/** Nội dung form; `code` chỉ có khi thêm mới, `rating` chỉ có ở nhà cung cấp. */
export interface PartnerFormValue extends SupplierUpdateRequest {
  code: string;
}

/**
 * Form thông tin chung của đối tác, dùng cho cả thêm mới (`partner` là `null`) và sửa. Đã duyệt thì tên và mã số thuế khóa lại:
 * muốn đổi phải lập đề nghị ở thẻ "Đổi tên, mã số thuế" (ADR 0069).
 */
@Component({
  selector: 'mep-partner-form',
  imports: [ReactiveFormsModule, MepDecimalInput, MepField, MepSelect, MepTextInput],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <div class="mep-form-grid">
        @if (partner() === null) {
          <mep-field [label]="'Mã ' + meta.noun" required [control]="form.controls.code" [hint]="codeHint">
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
        @if (meta.kind === 'SUPPLIER') {
          <mep-field label="Đánh giá" [control]="form.controls.rating">
            <mep-select formControlName="rating" emptyLabel="Chưa đánh giá" [options]="ratings" />
          </mep-field>
        }
        <mep-field class="mep-form-wide" label="Địa chỉ" [control]="form.controls.address">
          <mep-text-input formControlName="address" [maxLength]="500" [rows]="2" />
        </mep-field>
      </div>
      @if (locked()) {
        <p class="mep-note">
          Đã được duyệt nên tên và mã số thuế không sửa thẳng được. Hãy lập đề nghị ở thẻ “Đổi tên, mã số thuế”.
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
export class PartnerForm {
  /** Đối tác đang sửa; `null` là thêm mới. */
  readonly partner = input<PartnerView | null>(null);
  readonly busy = input(false);
  /** Lỗi của lần lưu gần nhất, để đưa vào từng ô. */
  readonly error = input<ApiError | null>(null);

  readonly submitted = output<PartnerFormValue>();
  readonly cancelled = output();

  protected readonly meta = inject(PARTNER);
  protected readonly ratings: readonly MepOption[] = RATINGS;
  protected readonly codeHint = CODE_HINT;
  protected readonly taxHint = TAX_CODE_HINT;
  protected readonly locked = computed(() => {
    const partner = this.partner();
    return partner !== null && partner.status !== 'DRAFT';
  });

  protected readonly form = new FormGroup({
    code: new FormControl<string | null>(null, [trimmedLength(1, 50), Validators.pattern(CODE_PATTERN)]),
    name: new FormControl<string | null>(null, trimmedLength(1, 200)),
    taxCode: new FormControl<string | null>(null, Validators.pattern(TAX_CODE_PATTERN)),
    address: new FormControl<string | null>(null, trimmedLength(0, 500)),
    paymentTermDays: new FormControl<string | null>('0', [Validators.required, decimalRange('0', '365')]),
    rating: new FormControl<string | null>(null),
  });

  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly injector = inject(Injector);

  constructor() {
    inject(UnsavedChanges).track(() => this.form.dirty, inject(DestroyRef));
    // Bản ghi chỉ đổi trong lúc sửa khi người dùng vừa lưu hoặc chọn tải lại (xem `withRecord`), nên chép lại là đúng.
    effect(() => {
      const partner = this.partner();
      untracked(() => this.fill(partner));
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
      focusFirstError(this.host, this.injector);
      return;
    }
    const value = this.form.getRawValue();
    this.submitted.emit({
      code: value.code?.trim() ?? '',
      name: value.name?.trim() ?? '',
      taxCode: textOrNull(value.taxCode),
      address: textOrNull(value.address),
      paymentTermDays: numberAttribute(value.paymentTermDays),
      rating: value.rating === null ? null : numberAttribute(value.rating),
    });
  }

  private fill(partner: PartnerView | null): void {
    if (partner === null) {
      return;
    }
    this.form.reset({
      code: partner.code,
      name: partner.name,
      taxCode: partner.taxCode,
      address: partner.address,
      paymentTermDays: String(partner.paymentTermDays),
      rating: partner.rating === undefined || partner.rating === null ? null : String(partner.rating),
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
    showFormErrors(this.form, error, FIELD_OF_CODE);
    focusFirstError(this.host, this.injector);
  }
}
