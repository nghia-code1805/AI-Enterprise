import { ChangeDetectionStrategy, Component, input, output, viewChild } from '@angular/core';
import type { InvoiceKind, SalesInvoiceView, SalesInvoiceWriteRequest } from '@api/generated';
import type { ApiError } from '@core/errors';
import { GoodsInvoiceForm } from './goods-form';
import { IncomeInvoiceForm } from './income-form';
import type { InvoiceStart } from './invoice-entry';

/** Form của đúng loại hóa đơn bán; loại không đổi sau khi lập. */
@Component({
  selector: 'mep-sales-invoice-form',
  imports: [GoodsInvoiceForm, IncomeInvoiceForm],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (kind() === 'GOODS') {
      <mep-goods-invoice-form
        [invoice]="invoice()"
        [start]="start()"
        [busy]="busy()"
        [error]="error()"
        (submitted)="submitted.emit($event)"
        (cancelled)="cancelled.emit()"
      />
    } @else {
      <mep-income-invoice-form
        [invoice]="invoice()"
        [start]="start()"
        [busy]="busy()"
        [error]="error()"
        (submitted)="submitted.emit($event)"
        (cancelled)="cancelled.emit()"
      />
    }
  `,
})
export class InvoiceForm {
  readonly kind = input.required<InvoiceKind>();
  readonly invoice = input<SalesInvoiceView | null>(null);
  readonly start = input<InvoiceStart>({ customerId: null, orgUnitId: null, salesOrderId: null });
  readonly busy = input(false);
  readonly error = input<ApiError | null>(null);
  readonly submitted = output<SalesInvoiceWriteRequest>();
  readonly cancelled = output();

  private readonly goods = viewChild(GoodsInvoiceForm);
  private readonly income = viewChild(IncomeInvoiceForm);

  markSaved(): void {
    (this.goods() ?? this.income())?.markSaved();
  }
}
