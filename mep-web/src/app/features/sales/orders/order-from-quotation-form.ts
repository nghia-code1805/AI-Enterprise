import { ChangeDetectionStrategy, Component, computed, effect, inject, input, output, untracked } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import type { QuotationView, SalesOrderFromQuotationRequest } from '@api/generated';
import { noLine, shownLines } from '@core/documents';
import { EntryForm } from '@core/forms';
import { vietnamToday } from '@shared/dates';
import { formatViDate } from '@shared/format';
import { trimmedLength } from '@shared/forms';
import { Lookups } from '@shared/lookups';
import { MepDateInput, MepField, MepLineGrid, MepLookup, MepRef, MepTextInput } from '@ui';
import { SHOWN_PRICED_COLUMNS } from '../common/priced-columns';
import { SalesTotals } from '../common/totals';
import { validityOn } from '../quotations/validity';

/** Form lập đơn bán từ báo giá đã duyệt: khách hàng, hàng và giá giữ như báo giá, chỉ hỏi xuất ở kho nào và ngày nào. */
@Component({
  selector: 'mep-order-from-quotation-form',
  imports: [ReactiveFormsModule, MepDateInput, MepField, MepLineGrid, MepLookup, MepRef, MepTextInput, SalesTotals],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form" novalidate (ngSubmit)="submit()">
      <dl class="mep-facts">
        <div>
          <dt>Khách hàng</dt>
          <dd><mep-ref kind="CUSTOMER" [id]="quotation().customerId" /></dd>
        </div>
        <div>
          <dt>Đơn vị</dt>
          <dd><mep-ref kind="ORG_UNIT" [id]="quotation().orgUnitId" /></dd>
        </div>
      </dl>
      <div class="mep-form-grid">
        <mep-field label="Kho xuất" required [control]="form.controls.warehouseId">
          <mep-lookup
            formControlName="warehouseId"
            placeholder="Gõ mã hoặc tên kho"
            [search]="lookups.warehouses"
            [resolve]="resolveWarehouse"
          />
        </mep-field>
        <mep-field label="Ngày đơn" required [control]="form.controls.docDate" [hint]="dateHint()">
          <mep-date-input formControlName="docDate" />
        </mep-field>
        <mep-field label="Ngày giao dự kiến" [control]="form.controls.deliveryDate">
          <mep-date-input formControlName="deliveryDate" />
        </mep-field>
        <mep-field class="mep-form-wide" label="Diễn giải" required [control]="form.controls.description">
          <mep-text-input formControlName="description" [maxLength]="1000" />
        </mep-field>
      </div>
      <h2>Hàng bán</h2>
      <mep-line-grid label="Hàng bán" [lines]="lines()" [columns]="columns" [createLine]="noLine" [readonly]="true" />
      <mep-sales-totals [of]="quotation()" />
      <p class="mep-form-hint">
        Hàng, đơn giá và chiết khấu chép từ báo giá; bán khác báo giá thì sửa ở bản nháp của đơn. Thuế giá trị gia tăng
        tính lại theo ngày đơn.
      </p>
      <div class="mep-form-actions">
        <button type="submit" class="mep-button" [disabled]="busy()">
          {{ busy() ? 'Đang lưu…' : 'Lập đơn nháp' }}
        </button>
        <button type="button" class="mep-button mep-button-secondary" [disabled]="busy()" (click)="cancelled.emit()">
          Hủy bỏ
        </button>
      </div>
    </form>
  `,
  styles: `
    .mep-facts {
      margin-bottom: 1.25rem;
    }
  `,
})
export class OrderFromQuotationForm extends EntryForm {
  readonly quotation = input.required<QuotationView>();
  readonly submitted = output<SalesOrderFromQuotationRequest>();

  protected readonly lookups = inject(Lookups);
  protected readonly resolveWarehouse = this.lookups.resolve('WAREHOUSE');
  protected readonly columns = SHOWN_PRICED_COLUMNS;
  protected readonly noLine = noLine;
  protected readonly lines = computed(() => shownLines(this.quotation().lines));

  protected readonly form = new FormGroup({
    warehouseId: new FormControl<string | null>(null, Validators.required),
    docDate: new FormControl<string | null>(null, Validators.required),
    deliveryDate: new FormControl<string | null>(null),
    description: new FormControl<string | null>(null, trimmedLength(1, 1000)),
  });

  protected readonly dateHint = computed(() => {
    const { docDate, validUntil } = this.quotation();
    const until = validUntil === null ? '' : ` đến ${formatViDate(validUntil)}`;
    return `Từ ${formatViDate(docDate)}${until}, theo thời hạn của báo giá.`;
  });

  constructor() {
    super();
    effect(() => {
      const quotation = this.quotation();
      untracked(() => {
        const today = vietnamToday();
        this.form.reset({
          // Ngoài thời hạn của báo giá thì không tự chọn ngày thay người dùng.
          docDate: validityOn(quotation, today) === 'VALID' ? today : null,
          description: quotation.description,
        });
      });
    });
  }

  protected submit(): void {
    if (!this.complete()) {
      return;
    }
    const { warehouseId, docDate, deliveryDate, description } = this.form.getRawValue();
    this.submitted.emit({
      quotationId: this.quotation().id,
      warehouseId: warehouseId ?? '',
      docDate: docDate ?? '',
      deliveryDate,
      description: description?.trim() ?? null,
    });
  }
}
