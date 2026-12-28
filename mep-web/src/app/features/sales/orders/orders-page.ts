import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import type { SalesOrderSummaryView } from '@api/generated';
import { SessionStore } from '@core/session';
import { DOCUMENT_STATUSES, documentStatusLabel, isDocumentStatus } from '@shared/document';
import { Lookups } from '@shared/lookups';
import { MepColumn, MepDataTable, MepDateInput, MepFilterBar, MepLookup, MepPageHeader, MepSelect } from '@ui';
import { defaultRange, lastYear, OrderFilter, OrderListStore } from './order.store';

type OptionalFilter = 'q' | 'status' | 'customerId';

/** Danh sách đơn bán trong một khoảng ngày; mở ra từ đầu tháng trước tới cuối tháng này. */
@Component({
  selector: 'mep-orders-page',
  imports: [FormsModule, RouterLink, MepDataTable, MepDateInput, MepFilterBar, MepLookup, MepPageHeader, MepSelect],
  providers: [OrderListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Đơn bán">
      @if (canCreate()) {
        <a actions class="mep-button" routerLink="new">Lập đơn bán</a>
      }
    </mep-page-header>
    <mep-filter-bar
      placeholder="Tìm số đơn, diễn giải"
      [search]="store.filter().q ?? null"
      [active]="filtered()"
      (searchChange)="set('q', $event)"
      (cleared)="clear()"
    >
      <mep-select
        ariaLabel="Trạng thái"
        emptyLabel="Mọi trạng thái"
        [options]="statuses"
        [ngModel]="store.filter().status ?? null"
        (ngModelChange)="set('status', $event)"
      />
      <mep-lookup
        class="mep-orders-customer"
        ariaLabel="Khách hàng"
        placeholder="Mọi khách hàng"
        [compact]="true"
        [search]="lookups.customers"
        [resolve]="resolveCustomer"
        [ngModel]="store.filter().customerId ?? null"
        (ngModelChange)="set('customerId', $event)"
      />
      <span class="mep-orders-range">
        Ngày đơn từ
        <mep-date-input
          ariaLabel="Từ ngày"
          [ngModel]="store.filter().from"
          (ngModelChange)="setRange('from', $event)"
        />
        đến
        <mep-date-input ariaLabel="Đến ngày" [ngModel]="store.filter().to" (ngModelChange)="setRange('to', $event)" />
      </span>
    </mep-filter-bar>
    <mep-data-table
      label="Đơn bán"
      emptyText="Chưa có đơn bán nào trong khoảng ngày này."
      [columns]="columns"
      [rows]="store.items()"
      [totalItems]="store.totalItems()"
      [page]="store.page()"
      [size]="store.size()"
      [sort]="store.sort()"
      [loading]="store.loading()"
      [rowLink]="linkOf"
      [filtered]="filtered()"
      [error]="store.error()?.detail ?? null"
      (pageChange)="store.setPage($event.page, $event.size)"
      (sortChange)="store.setSort($event)"
      (retry)="store.reload()"
      (clearFilter)="clear()"
    />
    @if (canWiden()) {
      <p>
        <button type="button" class="mep-link-button" (click)="widen()">Tìm trong 12 tháng gần đây</button>
      </p>
    }
  `,
  styles: `
    .mep-orders-customer {
      flex: 0 1 18rem;
    }
    .mep-orders-range {
      display: inline-flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0.5rem;
    }
    .mep-orders-range mep-date-input {
      width: 9rem;
    }
  `,
})
export class OrdersPage {
  protected readonly store = inject(OrderListStore);
  protected readonly lookups = inject(Lookups);
  private readonly session = inject(SessionStore);

  protected readonly resolveCustomer = this.lookups.resolve('CUSTOMER');
  protected readonly statuses = DOCUMENT_STATUSES.map((value) => ({ value, label: documentStatusLabel(value) }));
  protected readonly canCreate = computed(() => this.session.can('sales.order:create'));
  protected readonly filtered = computed(() => {
    const { from, to, ...others } = this.store.filter();
    const usual = defaultRange();
    return Object.keys(others).length > 0 || from !== usual.from || to !== usual.to;
  });
  /** Không thấy gì mà khoảng ngày còn hẹp hơn một năm: mời tìm rộng ra, giữ các điều kiện khác. */
  protected readonly canWiden = computed(
    () =>
      !this.store.loading() &&
      this.store.error() === null &&
      this.store.totalItems() === 0 &&
      this.store.filter().from > lastYear().from,
  );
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

  protected set(key: OptionalFilter, value: string | null): void {
    const { [key]: before, ...others } = this.store.filter();
    if (value === (before ?? null)) {
      return;
    }
    if (value === null || (key === 'status' && !isDocumentStatus(value))) {
      this.store.setFilter(others);
    } else {
      this.store.setFilter({ ...others, [key]: value } as OrderFilter);
    }
  }

  /** Ngày đang gõ dở là `null`: chờ gõ xong. */
  protected setRange(key: 'from' | 'to', value: string | null): void {
    if (value !== null && value !== this.store.filter()[key]) {
      this.store.setFilter({ ...this.store.filter(), [key]: value });
    }
  }

  protected widen(): void {
    this.store.setFilter({ ...this.store.filter(), ...lastYear() });
  }

  protected clear(): void {
    this.store.setFilter(defaultRange());
  }
}
