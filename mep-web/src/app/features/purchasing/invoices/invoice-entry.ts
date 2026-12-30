import { ChangeDetectionStrategy, Component, Directive, inject, input, output, signal } from '@angular/core';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import type { SupplierInvoiceKind, SupplierInvoiceView, SupplierInvoiceWriteRequest } from '@api/generated';
import { LinesForm } from '@core/forms';
import { vietnamToday } from '@shared/dates';
import { textOrNull, trimmedLength } from '@shared/forms';
import { Lookups } from '@shared/lookups';
import { MepDateInput, MepField, MepLookup, MepTextInput } from '@ui';

/** Điều đã biết khi mở form lập mới: bấm từ danh sách chờ hóa đơn thì có sẵn nhà cung cấp và đơn vị. */
export interface InvoiceStart {
  supplierId: string | null;
  orgUnitId: string | null;
}

const text = (min: number, max: number) => new FormControl<string | null>(null, trimmedLength(min, max));
const required = () => new FormControl<string | null>(null, Validators.required);

/** Các ô đầu hóa đơn, giống nhau ở cả ba loại. */
export const headerControls = () => ({
  supplierId: required(),
  orgUnitId: required(),
  docDate: required(),
  invoiceSeries: text(0, 20),
  invoiceNo: text(1, 50),
  invoiceDate: required(),
  description: text(1, 1000),
});
export type HeaderControls = ReturnType<typeof headerControls>;
type HeaderValue = Record<keyof HeaderControls, string | null>;

/** Đầu hóa đơn: bên bán, đơn vị, số và ngày trên hóa đơn giấy. */
@Component({
  selector: 'mep-invoice-header',
  imports: [ReactiveFormsModule, MepDateInput, MepField, MepLookup, MepTextInput],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let form = controls();
    <div class="mep-form-grid">
      <mep-field label="Nhà cung cấp" required [control]="form.supplierId">
        <mep-lookup
          [formControl]="form.supplierId"
          placeholder="Gõ mã, tên hoặc mã số thuế"
          [search]="lookups.suppliers"
          [resolve]="resolveSupplier"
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
      <mep-field label="Ngày chứng từ" required [control]="form.docDate">
        <mep-date-input [formControl]="form.docDate" />
      </mep-field>
      <mep-field label="Ký hiệu hóa đơn" [control]="form.invoiceSeries">
        <mep-text-input [formControl]="form.invoiceSeries" [maxLength]="20" />
      </mep-field>
      <mep-field label="Số hóa đơn" required [control]="form.invoiceNo">
        <mep-text-input [formControl]="form.invoiceNo" [maxLength]="50" />
      </mep-field>
      <mep-field
        label="Ngày hóa đơn"
        required
        [control]="form.invoiceDate"
        hint="Thuế suất và hạn thanh toán tính theo ngày này"
      >
        <mep-date-input [formControl]="form.invoiceDate" />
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
  protected readonly resolveSupplier = this.lookups.resolve('SUPPLIER');
  protected readonly resolveOrgUnit = this.lookups.resolve('ORG_UNIT');
}

/** Phần chung của ba form hóa đơn mua (hàng hóa, dịch vụ, tài sản). */
@Directive()
export abstract class InvoiceEntry extends LinesForm {
  /** Bản nháp đang sửa; `null` là lập mới. */
  readonly invoice = input<SupplierInvoiceView | null>(null);
  readonly start = input<InvoiceStart>({ supplierId: null, orgUnitId: null });
  readonly submitted = output<SupplierInvoiceWriteRequest>();

  protected readonly lookups = inject(Lookups);
  /** Cộng tiền trước thuế của các dòng đã đủ số. */
  protected readonly total = signal('0');

  protected headerOf(invoice: SupplierInvoiceView | null): HeaderValue {
    const today = vietnamToday();
    return {
      supplierId: invoice?.supplierId ?? this.start().supplierId,
      orgUnitId: invoice?.orgUnitId ?? this.start().orgUnitId ?? this.ownUnit('purchasing.supplier-invoice:create'),
      docDate: invoice?.docDate ?? today,
      invoiceSeries: invoice?.invoiceSeries ?? null,
      invoiceNo: invoice?.invoiceNo ?? null,
      invoiceDate: invoice?.invoiceDate ?? today,
      description: invoice?.description ?? null,
    };
  }

  /** Chọn đơn vị của hóa đơn thì điền sẵn cho các dòng chưa có đơn vị. */
  protected fillUnit(field: string, unit: string | null): void {
    for (const line of this.lines.controls) {
      const control = line.controls[field];
      if (control?.pristine && control.value === null) {
        control.setValue(unit);
      }
    }
  }

  protected emit(
    kind: SupplierInvoiceKind,
    header: HeaderValue,
    lines: Partial<Pick<SupplierInvoiceWriteRequest, 'lines' | 'serviceLines' | 'assetLines'>>,
  ): void {
    this.submitted.emit({
      kind,
      supplierId: header.supplierId ?? '',
      orgUnitId: header.orgUnitId ?? '',
      docDate: header.docDate ?? '',
      invoiceSeries: textOrNull(header.invoiceSeries),
      invoiceNo: header.invoiceNo?.trim() ?? '',
      invoiceDate: header.invoiceDate ?? '',
      description: header.description?.trim() ?? '',
      lines: null,
      serviceLines: null,
      assetLines: null,
      ...lines,
    });
  }
}
