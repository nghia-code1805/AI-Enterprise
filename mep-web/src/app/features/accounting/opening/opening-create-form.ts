import { ChangeDetectionStrategy, Component, inject, output } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { OpeningBalanceCreateRequest } from '@api/generated';
import { EntryForm } from '@core/forms';
import { monthStart, vietnamToday } from '@shared/dates';
import { trimmedLength } from '@shared/forms';
import { Lookups } from '@shared/lookups';
import { MepDateInput, MepField, MepLookup, MepTextInput } from '@ui';

/** Thông tin chung của chứng từ số dư đầu kỳ. */
@Component({
  selector: 'mep-opening-create-form',
  imports: [MepDateInput, MepField, MepLookup, MepTextInput, ReactiveFormsModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <div class="mep-form-grid">
        <mep-field
          label="Ngày chuyển đổi"
          required
          hint="Ngày đầu một tháng. Sổ sách trên hệ thống bắt đầu từ ngày này, không ghi được bút toán trước đó."
          [control]="form.controls.docDate"
        >
          <mep-date-input formControlName="docDate" />
        </mep-field>
        <mep-field label="Đơn vị" required [control]="form.controls.orgUnitId">
          <mep-lookup
            formControlName="orgUnitId"
            placeholder="Gõ mã hoặc tên đơn vị"
            [search]="lookups.orgUnits"
            [resolve]="resolveOrgUnit"
          />
        </mep-field>
        <mep-field class="mep-form-wide" label="Diễn giải" required [control]="form.controls.description">
          <mep-text-input formControlName="description" [maxLength]="1000" />
        </mep-field>
      </div>
      <div class="mep-form-actions">
        <button type="submit" class="mep-button" [disabled]="busy()">
          {{ busy() ? 'Đang lưu…' : 'Lập chứng từ' }}
        </button>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="busy()" (click)="cancelled.emit()">
          Hủy bỏ
        </button>
      </div>
    </form>
  `,
})
export class OpeningCreateForm extends EntryForm {
  readonly submitted = output<OpeningBalanceCreateRequest>();

  protected readonly lookups = inject(Lookups);
  protected readonly resolveOrgUnit = this.lookups.resolve('ORG_UNIT');
  protected readonly form = new FormGroup({
    docDate: new FormControl<string | null>(monthStart(vietnamToday()), Validators.required),
    orgUnitId: new FormControl<string | null>(null, Validators.required),
    description: new FormControl<string | null>('Số dư chuyển từ sổ cũ', trimmedLength(1, 1000)),
  });

  protected submit(): void {
    if (this.complete()) {
      const { docDate, orgUnitId, description } = this.form.getRawValue();
      this.submitted.emit({
        docDate: docDate ?? '',
        orgUnitId: orgUnitId ?? '',
        description: description?.trim() ?? '',
      });
    }
  }
}
