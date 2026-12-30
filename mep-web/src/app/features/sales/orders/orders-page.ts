import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { SessionStore } from '@core/session';
import { Lookups } from '@shared/lookups';
import { MepColumn, MepDocumentList, MepLookup, MepPageHeader, MepSelect } from '@ui';
import { DELIVERING } from '../common/names';
import { OrderListStore, OrderRow } from './order.store';

/** Danh sách đơn bán trong một khoảng ngày; mở ra từ đầu tháng trước tới cuối tháng này. */
@Component({
  selector: 'mep-orders-page',
  imports: [FormsModule, RouterLink, MepDocumentList, MepLookup, MepPageHeader, MepSelect],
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
      <mep-select
        ariaLabel="Tình trạng giao hàng"
        emptyLabel="Đã và chưa giao hàng"
        [options]="[{ value: 'true', label: 'Chờ giao hàng' }]"
        [ngModel]="store.filter().awaitingDelivery ?? null"
        (ngModelChange)="list.set('awaitingDelivery', $event)"
      />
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
  protected readonly columns: readonly MepColumn<OrderRow>[] = [
    { field: 'docNo', header: 'Số', sortable: true, emptyText: 'Chưa có số' },
    { field: 'docDate', header: 'Ngày', type: 'date', sortable: true },
    { field: 'customerId', header: 'Khách hàng', type: 'ref', refKind: 'CUSTOMER' },
    { field: 'description', header: 'Diễn giải' },
    { field: 'totalAmount', header: 'Tổng tiền', type: 'money' },
    { field: 'delivering', header: 'Giao hàng', type: 'tag', tags: DELIVERING },
    { field: 'status', header: 'Trạng thái', type: 'status' },
  ];
  protected readonly linkOf = (row: OrderRow): string => `/sales/orders/${row.id}`;

  constructor() {
    this.store.load();
  }
}
