import { ChangeDetectionStrategy, Component, Directive, inject, input, output, signal } from '@angular/core';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import type { SalesInvoiceView, SalesInvoiceWriteRequest } from '@api/generated';
import { LinesForm } from '@core/forms';
import { vietnamToday } from '@shared/dates';
import { trimmedLength } from '@shared/forms';
import { Lookups } from '@shared/lookups';
import { MepDateInput, MepField, MepLookup, MepTextInput } from '@ui';

/** Điều đã biết khi mở form lập mới, từ danh sách chờ hóa đơn hoặc từ trang đơn bán. */
export interface InvoiceStart {
  customerId: string | null;
  orgUnitId: string | null;
  /** Chỉ tích sẵn hàng của đơn này. */
  salesOrderId: string | null;
}

const required = () => new FormControl<string | null>(null, Validators.required);

/** Các ô đầu hóa đơn, giống nhau ở hai loại. */
export const headerControls = () => ({
  customerId: required(),
  orgUnitId: required(),
  docDate: required(),
  description: new FormControl<string | null>(null, trimmedLength(1, 1000)),
});
export type HeaderControls = ReturnType<typeof headerControls>;
type HeaderValue = Record<keyof HeaderControls, string | null>;

@Component({
  selector: 'mep-sales-invoice-header',
  imports: [ReactiveFormsModule, MepDateInput, MepField, MepLookup, MepTextInput],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let form = controls();
    <div class="mep-form-grid">
      <mep-field label="Khách hàng" required [control]="form.customerId">
        <mep-lookup
          [formControl]="form.customerId"
          placeholder="Gõ mã, tên hoặc mã số thuế"
          [search]="lookups.customers"
          [resolve]="resolveCustomer"
        />
      </mep-field>
      <mep-field label="Đơn vị" required [control]="form.orgUnitId">
        <mep-lookup
          [formControl]="form.orgUnitId"
          placeholder="Gõ mã hoặc tên đơn vị"
          [search]="lookups.orgUnits"
          [resolve]="resolveOrgUnit"
        />
      </mep-field>
      <mep-field label="Ngày hóa đơn" required [control]="form.docDate" hint="Thuế suất tính theo ngày này">
        <mep-date-input [formControl]="form.docDate" />
      </mep-field>
      <mep-field class="mep-form-wide" label="Diễn giải" required [control]="form.description">
        <mep-text-input [formControl]="form.description" [maxLength]="1000" />
      </mep-field>
    </div>
  `,
})
export class InvoiceHeader {
  readonly controls = input.required<HeaderControls>();
  protected readonly lookups = inject(Lookups);
  protected readonly resolveCustomer = this.lookups.resolve('CUSTOMER');
  protected readonly resolveOrgUnit = this.lookups.resolve('ORG_UNIT');
}

/** Phần chung của form hóa đơn bán hàng và hóa đơn thu nhập khác. */
@Directive()
export abstract class InvoiceEntry extends LinesForm {
  /** Bản nháp đang sửa; `null` là lập mới. */
  readonly invoice = input<SalesInvoiceView | null>(null);
  readonly start = input<InvoiceStart>({ customerId: null, orgUnitId: null, salesOrderId: null });
  readonly submitted = output<SalesInvoiceWriteRequest>();

  /** Cộng tiền trước thuế của các dòng đã đủ số. */
  protected readonly total = signal('0');

  protected headerOf(invoice: SalesInvoiceView | null): HeaderValue {
    return {
      customerId: invoice?.customerId ?? this.start().customerId,
      orgUnitId: invoice?.orgUnitId ?? this.start().orgUnitId ?? this.ownUnit('sales.invoice:create'),
      docDate: invoice?.docDate ?? vietnamToday(),
      description: invoice?.description ?? null,
    };
  }

  protected emit(header: HeaderValue, lines: Pick<SalesInvoiceWriteRequest, 'kind' | 'lines' | 'incomeLines'>): void {
    this.submitted.emit({
      customerId: header.customerId ?? '',
      orgUnitId: header.orgUnitId ?? '',
      docDate: header.docDate ?? '',
      description: header.description?.trim() ?? '',
      ...lines,
    });
  }
}
