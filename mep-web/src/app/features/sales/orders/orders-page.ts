import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import type { SalesOrderSummaryView } from '@api/generated';
import { SessionStore } from '@core/session';
import { Lookups } from '@shared/lookups';
import { MepColumn, MepDocumentList, MepLookup, MepPageHeader } from '@ui';
import { OrderListStore } from './order.store';

/** Danh sách đơn bán trong một khoảng ngày; mở ra từ đầu tháng trước tới cuối tháng này. */
@Component({
  selector: 'mep-orders-page',
  imports: [FormsModule, RouterLink, MepDocumentList, MepLookup, MepPageHeader],
  providers: [OrderListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Đơn bán">
      @if (canCreate()) {
        <a actions class="mep-button" routerLink="new">Lập đơn bán</a>
      }
    </mep-page-header>
    <mep-document-list
      #list
      label="Đơn bán"
      placeholder="Tìm số đơn, diễn giải"
      dateLabel="Ngày đơn"
      emptyText="Chưa có đơn bán nào trong khoảng ngày này."
      [store]="store"
      [columns]="columns"
      [rowLink]="linkOf"
    >
      <mep-lookup
        class="mep-orders-customer"
        ariaLabel="Khách hàng"
        placeholder="Mọi khách hàng"
        [compact]="true"
        [search]="lookups.customers"
        [resolve]="resolveCustomer"
        [ngModel]="store.filter().customerId ?? null"
        (ngModelChange)="list.set('customerId', $event)"
      />
    </mep-document-list>
  `,
  styles: `
    .mep-orders-customer {
      flex: 0 1 18rem;
    }
  `,
})
export class OrdersPage {
  protected readonly store = inject(OrderListStore);
  protected readonly lookups = inject(Lookups);
  private readonly session = inject(SessionStore);

  protected readonly resolveCustomer = this.lookups.resolve('CUSTOMER');
  protected readonly canCreate = computed(() => this.session.can('sales.order:create'));
  protected readonly columns: readonly MepColumn<SalesOrderSummaryView>[] = [
    { field: 'docNo', header: 'Số', sortable: true, emptyText: 'Chưa có số' },
    { field: 'docDate', header: 'Ngày', type: 'date', sortable: true },
    { field: 'customerId', header: 'Khách hàng', type: 'ref', refKind: 'CUSTOMER' },
    { field: 'description', header: 'Diễn giải' },
    { field: 'totalAmount', header: 'Tổng tiền', type: 'money' },
    { field: 'status', header: 'Trạng thái', type: 'status' },
  ];
  protected readonly linkOf = (row: SalesOrderSummaryView): string => `/sales/orders/${row.id}`;

  constructor() {
    this.store.load();
  }
}
