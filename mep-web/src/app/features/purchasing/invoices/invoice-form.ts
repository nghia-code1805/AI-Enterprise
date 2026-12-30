import { ChangeDetectionStrategy, Component, input, output, viewChild } from '@angular/core';
import type { SupplierInvoiceKind, SupplierInvoiceView, SupplierInvoiceWriteRequest } from '@api/generated';
import type { ApiError } from '@core/errors';
import { AssetInvoiceForm } from './asset-form';
import { GoodsInvoiceForm } from './goods-form';
import type { InvoiceStart } from './invoice-entry';
import { ServiceInvoiceForm } from './service-form';

/** Form của đúng loại hóa đơn mua; loại không đổi sau khi lập. */
@Component({
  selector: 'mep-supplier-invoice-form',
  imports: [AssetInvoiceForm, GoodsInvoiceForm, ServiceInvoiceForm],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (kind()) {
      @case ('GOODS') {
        <mep-goods-invoice-form
          [invoice]="invoice()"
          [start]="start()"
          [busy]="busy()"
          [error]="error()"
          (submitted)="submitted.emit($event)"
          (cancelled)="cancelled.emit()"
        />
      }
      @case ('SERVICE') {
        <mep-service-invoice-form
          [invoice]="invoice()"
          [start]="start()"
          [busy]="busy()"
          [error]="error()"
          (submitted)="submitted.emit($event)"
          (cancelled)="cancelled.emit()"
        />
      }
      @case ('ASSET') {
        <mep-asset-invoice-form
          [invoice]="invoice()"
          [start]="start()"
          [busy]="busy()"
          [error]="error()"
          (submitted)="submitted.emit($event)"
          (cancelled)="cancelled.emit()"
        />
      }
    }
  `,
})
export class InvoiceForm {
  readonly kind = input.required<SupplierInvoiceKind>();
  readonly invoice = input<SupplierInvoiceView | null>(null);
  readonly start = input<InvoiceStart>({ supplierId: null, orgUnitId: null });
  readonly busy = input(false);
  readonly error = input<ApiError | null>(null);
  readonly submitted = output<SupplierInvoiceWriteRequest>();
  readonly cancelled = output();

  private readonly goods = viewChild(GoodsInvoiceForm);
  private readonly service = viewChild(ServiceInvoiceForm);
  private readonly asset = viewChild(AssetInvoiceForm);

  markSaved(): void {
    (this.goods() ?? this.service() ?? this.asset())?.markSaved();
  }
}
