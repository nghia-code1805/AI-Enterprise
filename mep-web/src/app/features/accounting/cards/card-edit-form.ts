import { ChangeDetectionStrategy, Component, effect, inject, input, output, untracked } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { EntryForm } from '@core/forms';
import { trimmedLength } from '@shared/forms';
import { Lookups } from '@shared/lookups';
import { MepField, MepLookup, MepTextInput } from '@ui';
import { Card, CARD, CardChanges } from './card';

/** Ba thứ sửa được trên thẻ; số tiền và thời gian là của chứng từ đã ghi sổ. */
@Component({
  selector: 'mep-card-edit-form',
  imports: [MepField, MepLookup, MepTextInput, ReactiveFormsModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <div class="mep-form-grid">
        <mep-field label="Tên" required [control]="form.controls.name">
          <mep-text-input formControlName="name" [maxLength]="200" />
        </mep-field>
        <mep-field [label]="meta.names.unit" required [control]="form.controls.orgUnitId">
          <mep-lookup
            formControlName="orgUnitId"
            placeholder="Gõ mã hoặc tên đơn vị"
            [search]="lookups.orgUnits"
            [resolve]="resolveOrgUnit"
          />
        </mep-field>
        <mep-field
          [label]="meta.names.expenseAccount"
          required
          hint="Áp cho các tháng chưa chạy; tháng đã ghi sổ giữ nguyên."
          [control]="form.controls.expenseAccount"
        >
          <mep-lookup
            formControlName="expenseAccount"
            placeholder="627, 641 hoặc 642"
            [search]="accounts"
            [resolve]="lookups.resolveAccount"
          />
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
export class CardEditForm extends EntryForm {
  readonly card = input.required<Card>();
  readonly submitted = output<CardChanges>();

  protected readonly meta = inject(CARD);
  protected readonly lookups = inject(Lookups);
  protected readonly resolveOrgUnit = this.lookups.resolve('ORG_UNIT');
  protected readonly accounts = this.lookups.accounts('627', '641', '642');
  protected readonly form = new FormGroup({
    name: new FormControl<string | null>(null, trimmedLength(1, 200)),
    orgUnitId: new FormControl<string | null>(null, Validators.required),
    expenseAccount: new FormControl<string | null>(null, Validators.required),
  });

  constructor() {
    super();
    effect(() => {
      const { name, orgUnitId, expenseAccount } = this.card();
      untracked(() => this.form.reset({ name, orgUnitId, expenseAccount }));
    });
  }

  protected submit(): void {
    if (this.complete()) {
      const { name, orgUnitId, expenseAccount } = this.form.getRawValue();
      this.submitted.emit({
        name: name?.trim() ?? '',
        orgUnitId: orgUnitId ?? '',
        expenseAccount: expenseAccount ?? '',
      });
    }
  }
}
