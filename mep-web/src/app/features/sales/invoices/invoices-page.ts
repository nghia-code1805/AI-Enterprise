import { optionsOf } from '@shared/records';
import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { SessionStore } from '@core/session';
import { Lookups } from '@shared/lookups';
import { MepColumn, MepDocumentList, MepLookup, MepPageHeader, MepSelect, MepTab, MepTabs } from '@ui';
import { ISSUE_FILTER, ISSUE_STATE } from '../common/einvoice';
import { INVOICE_KIND } from '../common/names';
import { AwaitingInvoices } from './awaiting-invoices';
import { InvoiceListStore, InvoiceRow } from './invoice.store';

const TABS: readonly MepTab[] = [
  { key: 'invoices', label: 'Hóa đơn' },
  { key: 'awaiting', label: 'Chờ lập hóa đơn' },
];

/** Danh sách hóa đơn bán. */
@Component({
  selector: 'mep-sales-invoice-list',
  imports: [FormsModule, MepDocumentList, MepLookup, MepSelect],
  providers: [InvoiceListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-document-list
      #list
      label="Hóa đơn bán"
      placeholder="Tìm số chứng từ, số hóa đơn, diễn giải"
      dateLabel="Ngày hóa đơn"
      emptyText="Chưa có hóa đơn bán nào trong khoảng ngày này."
      [store]="store"
      [columns]="columns"
      [rowLink]="linkOf"
    >
      <mep-select
        ariaLabel="Phát hành"
        emptyLabel="Mọi tình trạng phát hành"
        [options]="issues"
        [ngModel]="store.filter().einvoiceStatus ?? null"
        (ngModelChange)="list.set('einvoiceStatus', $event)"
      />
      <mep-select
        ariaLabel="Loại hóa đơn"
        emptyLabel="Mọi loại"
        [options]="kinds"
        [ngModel]="store.filter().kind ?? null"
        (ngModelChange)="list.set('kind', $event)"
      />
      <mep-lookup
        class="mep-invoices-customer"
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
    .mep-invoices-customer {
      flex: 0 1 18rem;
    }
  `,
})
export class InvoiceList {
  protected readonly store = inject(InvoiceListStore);
  protected readonly lookups = inject(Lookups);

  protected readonly kinds = optionsOf(INVOICE_KIND);
  protected readonly issues = ISSUE_FILTER;
  protected readonly resolveCustomer = this.lookups.resolve('CUSTOMER');
  protected readonly columns: readonly MepColumn<InvoiceRow>[] = [
    { field: 'docNo', header: 'Số', sortable: true, emptyText: 'Chưa có số' },
    { field: 'docDate', header: 'Ngày', type: 'date', sortable: true },
    { field: 'customerId', header: 'Khách hàng', type: 'ref', refKind: 'CUSTOMER' },
    { field: 'kindText', header: 'Loại' },
    { field: 'totalAmount', header: 'Tổng tiền', type: 'money' },
    { field: 'paperNo', header: 'Số hóa đơn điện tử' },
    { field: 'issue', header: 'Phát hành', type: 'tag', tags: ISSUE_STATE },
    { field: 'status', header: 'Trạng thái', type: 'status' },
  ];
  protected readonly linkOf = (row: InvoiceRow): string => `/sales/invoices/${row.id}`;

  constructor() {
    this.store.load();
  }
}

/** Hóa đơn bán: danh sách, và hàng đã giao đang chờ lập hóa đơn. */
@Component({
  selector: 'mep-sales-invoices-page',
  imports: [AwaitingInvoices, InvoiceList, MepPageHeader, MepTabs, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Hóa đơn bán">
      @if (canCreate()) {
        <a actions class="mep-button" routerLink="new">Lập hóa đơn bán</a>
      }
    </mep-page-header>
    <mep-tabs label="Hóa đơn bán" [tabs]="tabs" [active]="active()" (activeChange)="open($event)" />
    <section role="tabpanel" [id]="'panel-' + active()" [attr.aria-labelledby]="'tab-' + active()">
      @if (active() === 'awaiting') {
        <mep-awaiting-sales-invoices />
      } @else {
        <mep-sales-invoice-list />
      }
    </section>
  `,
})
export class InvoicesPage {
  /** Từ `?tab=`. */
  readonly tab = input<string>();
  private readonly router = inject(Router);
  private readonly session = inject(SessionStore);

  protected readonly tabs = TABS;
  protected readonly active = computed(() => (this.tab() === 'awaiting' ? 'awaiting' : 'invoices'));
  protected readonly canCreate = computed(() => this.session.can('sales.invoice:create'));

  protected open(tab: string): void {
    void this.router.navigate([], { queryParams: { tab }, replaceUrl: true });
  }
}
