import {
  ChangeDetectionStrategy,
  Component,
  effect,
  inject,
  input,
  numberAttribute,
  output,
  untracked,
} from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import type { ItemWarehouseSettingWriteRequest } from '@api/generated';
import { MAX_NUMBER } from '@core/documents';
import { EntryForm } from '@core/forms';
import { decimalRange } from '@shared/forms';
import { Lookups } from '@shared/lookups';
import { MepDecimalInput, MepField, MepLookup } from '@ui';
import type { ItemSetting } from './item-setting.store';

@Component({
  selector: 'mep-item-setting-form',
  imports: [ReactiveFormsModule, MepDecimalInput, MepField, MepLookup],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <div class="mep-form-grid">
        <mep-field
          label="Ô cố định"
          [control]="form.controls.fixedLocationId"
          hint="Phiếu nhập điền sẵn ô này. Để trống thì hệ thống gợi ý ô đang có cùng mặt hàng."
        >
          <mep-lookup
            formControlName="fixedLocationId"
            placeholder="Gõ mã ô"
            [search]="locations"
            [resolve]="resolveLocation"
          />
        </mep-field>
        <mep-field
          label="Tồn tối thiểu"
          [control]="form.controls.minQuantity"
          hint="Theo đơn vị cơ sở. Còn dùng được ít hơn số này thì hiện ở Cảnh báo kho."
        >
          <mep-decimal-input formControlName="minQuantity" kind="quantity" />
        </mep-field>
        <mep-field
          label="Báo trước hạn dùng (ngày)"
          [control]="form.controls.expiryWarningDays"
          hint="Chỉ cho mặt hàng theo dõi hạn dùng. Để trống là 30 ngày."
        >
          <mep-decimal-input formControlName="expiryWarningDays" kind="integer" />
        </mep-field>
      </div>
      <div class="mep-form-actions">
        <button type="submit" class="mep-button" [disabled]="busy()">{{ busy() ? 'Đang lưu…' : 'Lưu' }}</button>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="busy()" (click)="cancelled.emit()">
          Hủy bỏ
        </button>
      </div>
    </form>
  `,
})
export class ItemSettingForm extends EntryForm {
  readonly setting = input.required<ItemSetting>();
  readonly submitted = output<ItemWarehouseSettingWriteRequest>();

  private readonly lookups = inject(Lookups);
  protected readonly locations = this.lookups.locations(() => this.setting().warehouseId);
  protected readonly resolveLocation = this.lookups.resolve('LOCATION');
  protected readonly form = new FormGroup({
    fixedLocationId: new FormControl<string | null>(null),
    minQuantity: new FormControl<string | null>(null, decimalRange('0', MAX_NUMBER)),
    expiryWarningDays: new FormControl<string | null>(null, decimalRange('0', '3650')),
  });

  constructor() {
    super();
    effect(() => {
      const { fixedLocationId, minQuantity, expiryWarningDays } = this.setting();
      untracked(() =>
        this.form.reset({ fixedLocationId, minQuantity, expiryWarningDays: expiryWarningDays?.toString() ?? null }),
      );
    });
  }

  protected submit(): void {
    if (!this.complete()) {
      return;
    }
    const { fixedLocationId, minQuantity, expiryWarningDays } = this.form.getRawValue();
    this.submitted.emit({
      fixedLocationId,
      minQuantity,
      expiryWarningDays: expiryWarningDays === null ? null : numberAttribute(expiryWarningDays),
    });
  }
}
