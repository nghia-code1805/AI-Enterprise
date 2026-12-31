import { optionsOf } from '@shared/records';
import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { SessionStore } from '@core/session';
import { Lookups } from '@shared/lookups';
import { MepColumn, MepDocumentList, MepLookup, MepPageHeader, MepSelect, MepTab, MepTabs } from '@ui';
import { INVOICE_KIND } from '../common/names';
import { AwaitingInvoices } from './awaiting-invoices';
import { InvoiceListStore, InvoiceRow } from './invoice.store';

const TABS: readonly MepTab[] = [
  { key: 'invoices', label: 'Hóa đơn' },
  { key: 'awaiting', label: 'Chờ hóa đơn' },
];

/** Danh sách hóa đơn mua đã nhập. */
@Component({
  selector: 'mep-invoice-list',
  imports: [FormsModule, MepDocumentList, MepLookup, MepSelect],
  providers: [InvoiceListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-document-list
      #list
      label="Hóa đơn mua"
      placeholder="Tìm số chứng từ, số hóa đơn, diễn giải"
      dateLabel="Ngày chứng từ"
      emptyText="Chưa có hóa đơn mua nào trong khoảng ngày này."
      [store]="store"
      [columns]="columns()"
      [rowLink]="linkOf"
    >
      <mep-select
        ariaLabel="Loại hóa đơn"
        emptyLabel="Mọi loại"
        [options]="kinds"
        [ngModel]="store.filter().kind ?? null"
        (ngModelChange)="list.set('kind', $event)"
      />
      <mep-lookup
        class="mep-invoices-supplier"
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
    .mep-invoices-supplier {
      flex: 0 1 18rem;
    }
  `,
})
export class InvoiceList {
  protected readonly store = inject(InvoiceListStore);
  protected readonly lookups = inject(Lookups);
  private readonly session = inject(SessionStore);

  protected readonly kinds = optionsOf(INVOICE_KIND);
  protected readonly resolveSupplier = this.lookups.resolve('SUPPLIER');
  protected readonly columns = computed<readonly MepColumn<InvoiceRow>[]>(() => [
    { field: 'docNo', header: 'Số', sortable: true, emptyText: 'Chưa có số' },
    { field: 'docDate', header: 'Ngày', type: 'date', sortable: true },
    { field: 'supplierId', header: 'Nhà cung cấp', type: 'ref', refKind: 'SUPPLIER' },
    { field: 'paperNo', header: 'Số hóa đơn' },
    { field: 'kindText', header: 'Loại' },
    ...(this.session.can('purchasing.price:read')
      ? [{ field: 'totalAmount', header: 'Tổng tiền', type: 'money' } as const]
      : []),
    { field: 'dueDate', header: 'Hạn thanh toán', type: 'date' },
    { field: 'status', header: 'Trạng thái', type: 'status' },
  ]);
  protected readonly linkOf = (row: InvoiceRow): string => `/purchasing/invoices/${row.id}`;

  constructor() {
    this.store.load();
  }
}

/** Hóa đơn mua: danh sách, và hàng đã nhận đang chờ hóa đơn. */
@Component({
  selector: 'mep-invoices-page',
  imports: [AwaitingInvoices, InvoiceList, MepPageHeader, MepTabs, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Hóa đơn mua">
      @if (canCreate()) {
        <a actions class="mep-button" routerLink="new">Lập hóa đơn mua</a>
      }
    </mep-page-header>
    <mep-tabs label="Hóa đơn mua" [tabs]="tabs" [active]="active()" (activeChange)="open($event)" />
    <section role="tabpanel" [id]="'panel-' + active()" [attr.aria-labelledby]="'tab-' + active()">
      @if (active() === 'awaiting') {
        <mep-awaiting-invoices />
      } @else {
        <mep-invoice-list />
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
  protected readonly canCreate = computed(
    () => this.session.can('purchasing.supplier-invoice:create') && this.session.can('purchasing.price:read'),
  );

  protected open(tab: string): void {
    void this.router.navigate([], { queryParams: { tab }, replaceUrl: true });
  }
}
