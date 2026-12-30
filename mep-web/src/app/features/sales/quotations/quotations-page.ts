import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import type { QuotationSummaryView } from '@api/generated';
import { SessionStore } from '@core/session';
import { Lookups } from '@shared/lookups';
import { MepColumn, MepDocumentList, MepLookup, MepPageHeader, MepSelect } from '@ui';
import { QuotationListStore } from './quotation.store';

/** Danh sách báo giá. */
@Component({
  selector: 'mep-quotations-page',
  imports: [FormsModule, RouterLink, MepDocumentList, MepLookup, MepPageHeader, MepSelect],
  providers: [QuotationListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Báo giá">
      @if (canCreate()) {
        <a actions class="mep-button" routerLink="new">Lập báo giá</a>
      }
    </mep-page-header>
    <mep-document-list
      #list
      label="Báo giá"
      placeholder="Tìm số báo giá, diễn giải"
      dateLabel="Ngày báo giá"
      emptyText="Chưa có báo giá nào trong khoảng ngày này."
      [store]="store"
      [columns]="columns"
      [rowLink]="linkOf"
    >
      <mep-select
        ariaLabel="Đã thành đơn bán chưa"
        emptyLabel="Đã và chưa thành đơn"
        [options]="[{ value: 'true', label: 'Chờ lập đơn bán' }]"
        [ngModel]="store.filter().awaitingOrder ?? null"
        (ngModelChange)="list.set('awaitingOrder', $event)"
      />
      <mep-lookup
        class="mep-quotations-customer"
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
    .mep-quotations-customer {
      flex: 0 1 18rem;
    }
  `,
})
export class QuotationsPage {
  protected readonly store = inject(QuotationListStore);
  protected readonly lookups = inject(Lookups);
  private readonly session = inject(SessionStore);

  protected readonly resolveCustomer = this.lookups.resolve('CUSTOMER');
  protected readonly canCreate = computed(() => this.session.can('sales.quote:create'));
  protected readonly columns: readonly MepColumn<QuotationSummaryView>[] = [
    { field: 'docNo', header: 'Số', sortable: true, emptyText: 'Chưa có số' },
    { field: 'docDate', header: 'Ngày', type: 'date', sortable: true },
    { field: 'customerId', header: 'Khách hàng', type: 'ref', refKind: 'CUSTOMER' },
    { field: 'description', header: 'Diễn giải' },
    { field: 'totalAmount', header: 'Tổng tiền', type: 'money' },
    { field: 'validUntil', header: 'Hiệu lực đến', type: 'date' },
    { field: 'salesOrderId', header: 'Đơn bán', type: 'ref', refKind: 'DOCUMENT' },
    { field: 'status', header: 'Trạng thái', type: 'status' },
  ];
  protected readonly linkOf = (row: QuotationSummaryView): string => `/sales/quotations/${row.id}`;

  constructor() {
    this.store.load();
  }
}
