import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { SessionStore } from '@core/session';
import { Lookups } from '@shared/lookups';
import { MepColumn, MepDocumentList, MepLookup, MepPageHeader, MepSelect } from '@ui';
import { RECEIVING } from '../common/names';
import { OrderListStore, OrderRow } from './order.store';

/** Danh sách đơn mua. */
@Component({
  selector: 'mep-purchase-orders-page',
  imports: [FormsModule, RouterLink, MepDocumentList, MepLookup, MepPageHeader, MepSelect],
  providers: [OrderListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Đơn mua">
      @if (canCreate()) {
        <a actions class="mep-button" routerLink="new">Lập đơn mua</a>
      }
    </mep-page-header>
    <mep-document-list
      #list
      label="Đơn mua"
      placeholder="Tìm số đơn, diễn giải"
      dateLabel="Ngày đơn"
      emptyText="Chưa có đơn mua nào trong khoảng ngày này."
      [store]="store"
      [columns]="columns()"
      [rowLink]="linkOf"
    >
      <mep-select
        ariaLabel="Tình trạng nhận hàng"
        emptyLabel="Đã và chưa nhận hàng"
        [options]="[{ value: 'true', label: 'Chờ nhận hàng' }]"
        [ngModel]="store.filter().awaitingReceipt ?? null"
        (ngModelChange)="list.set('awaitingReceipt', $event)"
      />
      <mep-lookup
        class="mep-orders-supplier"
        ariaLabel="Nhà cung cấp"
        placeholder="Mọi nhà cung cấp"
        [compact]="true"
        [search]="lookups.suppliers"
        [resolve]="resolveSupplier"
        [ngModel]="store.filter().supplierId ?? null"
        (ngModelChange)="list.set('supplierId', $event)"
      />
    </mep-document-list>
  `,
  styles: `
    .mep-orders-supplier {
      flex: 0 1 18rem;
    }
  `,
})
export class OrdersPage {
  protected readonly store = inject(OrderListStore);
  protected readonly lookups = inject(Lookups);
  private readonly session = inject(SessionStore);

  protected readonly resolveSupplier = this.lookups.resolve('SUPPLIER');
  protected readonly canCreate = computed(() => this.session.can('purchasing.order:create'));
  protected readonly columns = computed<readonly MepColumn<OrderRow>[]>(() => [
    { field: 'docNo', header: 'Số', sortable: true, emptyText: 'Chưa có số' },
    { field: 'docDate', header: 'Ngày', type: 'date', sortable: true },
    { field: 'supplierId', header: 'Nhà cung cấp', type: 'ref', refKind: 'SUPPLIER' },
    { field: 'description', header: 'Diễn giải' },
    ...(this.session.can('purchasing.price:read')
      ? [{ field: 'totalAmount', header: 'Tổng tiền', type: 'money' } as const]
      : []),
    { field: 'receiving', header: 'Nhận hàng', type: 'tag', tags: RECEIVING },
    { field: 'status', header: 'Trạng thái', type: 'status' },
  ]);
  protected readonly linkOf = (row: OrderRow): string => `/purchasing/orders/${row.id}`;

  constructor() {
    this.store.load();
  }
}
