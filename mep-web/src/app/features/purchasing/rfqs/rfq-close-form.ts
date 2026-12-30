import { ChangeDetectionStrategy, Component, computed, effect, inject, input, output, untracked } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { RfqCloseRequest, RfqView } from '@api/generated';
import { EntryForm } from '@core/forms';
import { vietnamToday } from '@shared/dates';
import { Lookups } from '@shared/lookups';
import { MepDateInput, MepField, MepFieldError, MepLookup, MepMoney, MepRef, MepTag } from '@ui';
import { lowestTotals } from './rfq-comparison';

/** Chọn nhà cung cấp và khai kho, ngày của đơn mua sẽ lập. Chỉ nơi đã báo đủ mọi dòng mới có trong danh sách. */
@Component({
  selector: 'mep-rfq-close-form',
  imports: [ReactiveFormsModule, MepDateInput, MepField, MepFieldError, MepLookup, MepMoney, MepRef, MepTag],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2>Chọn nhà cung cấp</h2>
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <fieldset class="mep-rfq-choices">
        <legend>Nơi đã báo giá đủ mọi dòng</legend>
        @for (supplier of choices(); track supplier.supplierId) {
          <label>
            <input
              type="radio"
              formControlName="supplierId"
              [value]="supplier.supplierId"
              [attr.aria-invalid]="missingChoice() ? 'true' : null"
            />
            <span><mep-ref kind="SUPPLIER" [id]="supplier.supplierId" /></span>
            @if (supplier.amount !== null) {
              <mep-money [value]="supplier.amount" />
            }
            @if (lowest().has(supplier.supplierId)) {
              <mep-tag label="Thấp nhất" tone="good" />
            }
          </label>
        }
        <mep-field-error [control]="form.controls.supplierId" />
      </fieldset>
      <div class="mep-form-grid">
        <mep-field label="Kho nhận" required [control]="form.controls.warehouseId">
          <mep-lookup
            formControlName="warehouseId"
            placeholder="Gõ mã hoặc tên kho"
            [search]="lookups.warehouses"
            [resolve]="resolveWarehouse"
          />
        </mep-field>
        <mep-field label="Ngày đơn mua" required [control]="form.controls.docDate">
          <mep-date-input formControlName="docDate" />
        </mep-field>
      </div>
      <p class="mep-form-hint">Hệ thống lập đơn mua nháp theo đúng giá đã báo. Bạn xem lại đơn rồi gửi duyệt.</p>
      <div class="mep-form-actions">
        <button type="submit" class="mep-button" [disabled]="busy()">
          {{ busy() ? 'Đang lập đơn…' : 'Chọn và lập đơn mua' }}
        </button>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="busy()" (click)="cancelled.emit()">
          Hủy bỏ
        </button>
      </div>
    </form>
  `,
  styles: `
    .mep-rfq-choices {
      display: grid;
      gap: 0.5rem;
      max-width: 48rem;
      margin: 0 0 1rem;
      padding: 0.75rem 1rem;
      border: 1px solid var(--p-content-border-color, #e2e8f0);
      border-radius: 0.375rem;
    }
    .mep-rfq-choices label {
      display: grid;
      grid-template-columns: auto minmax(0, 1fr) auto auto;
      align-items: center;
      gap: 0.75rem;
    }
  `,
})
export class RfqCloseForm extends EntryForm {
  readonly rfq = input.required<RfqView>();
  readonly submitted = output<RfqCloseRequest>();

  protected readonly lookups = inject(Lookups);
  protected readonly resolveWarehouse = this.lookups.resolve('WAREHOUSE');
  protected readonly form = new FormGroup({
    supplierId: new FormControl<string | null>(null, Validators.required),
    warehouseId: new FormControl<string | null>(null, Validators.required),
    docDate: new FormControl<string | null>(vietnamToday(), Validators.required),
  });
  protected readonly choices = computed(() => this.rfq().suppliers.filter(({ complete }) => complete));
  protected readonly lowest = computed(() => lowestTotals(this.rfq().suppliers));

  constructor() {
    super();
    // Chỉ một nơi báo đủ thì chọn sẵn; nhiều nơi thì người mua tự quyết, giá thấp nhất không phải lúc nào cũng là nơi nên chọn.
    effect(() => {
      const [first, second] = this.choices();
      untracked(() => {
        if (first !== undefined && second === undefined) {
          this.form.controls.supplierId.setValue(first.supplierId);
        }
      });
    });
  }

  protected missingChoice(): boolean {
    const { touched, invalid } = this.form.controls.supplierId;
    return touched && invalid;
  }

  protected submit(): void {
    if (!this.complete()) {
      return;
    }
    const { supplierId, warehouseId, docDate } = this.form.getRawValue();
    this.submitted.emit({ supplierId: supplierId ?? '', warehouseId: warehouseId ?? '', docDate: docDate ?? '' });
  }
}
