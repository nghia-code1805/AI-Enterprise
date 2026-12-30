import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import type { PriceListSummaryView } from '@api/generated';
import { SessionStore } from '@core/session';
import { Lookups } from '@shared/lookups';
import { MepColumn, MepDataTable, MepFilterBar, MepLookup, MepOption, MepPageHeader, MepSelect } from '@ui';
import { PRICE_LIST_STATUS } from '../common/names';
import { PriceListFilter, PriceListListStore } from './price-list.store';

const STATUSES: readonly MepOption[] = Object.entries(PRICE_LIST_STATUS).map(([value, { label }]) => ({
  value,
  label,
}));

/** Danh sách bảng giá. */
@Component({
  selector: 'mep-price-lists-page',
  imports: [FormsModule, RouterLink, MepDataTable, MepFilterBar, MepLookup, MepPageHeader, MepSelect],
  providers: [PriceListListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Bảng giá">
      @if (canCreate()) {
        <a actions class="mep-button" routerLink="new">Lập bảng giá</a>
      }
    </mep-page-header>
    <mep-filter-bar
      placeholder="Tìm mã, tên bảng giá"
      [search]="store.filter().q ?? null"
      [active]="filtered()"
      (searchChange)="set('q', $event)"
      (cleared)="store.setFilter({})"
    >
      <mep-select
        ariaLabel="Trạng thái"
        emptyLabel="Mọi trạng thái"
        [options]="statuses"
        [ngModel]="store.filter().status ?? null"
        (ngModelChange)="set('status', $event)"
      />
      <mep-lookup
        class="mep-price-lists-customer"
        ariaLabel="Khách hàng"
        placeholder="Bảng riêng của khách hàng"
        [compact]="true"
        [search]="lookups.customers"
        [resolve]="resolveCustomer"
        [ngModel]="store.filter().customerId ?? null"
        (ngModelChange)="set('customerId', $event)"
      />
    </mep-filter-bar>
    <mep-data-table
      label="Bảng giá"
      emptyText="Chưa có bảng giá nào."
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
      (clearFilter)="store.setFilter({})"
    />
  `,
  styles: `
    .mep-price-lists-customer {
      flex: 0 1 18rem;
    }
  `,
})
export class PriceListsPage {
  protected readonly store = inject(PriceListListStore);
  protected readonly lookups = inject(Lookups);
  private readonly session = inject(SessionStore);

  protected readonly statuses = STATUSES;
  protected readonly resolveCustomer = this.lookups.resolve('CUSTOMER');
  protected readonly canCreate = computed(() => this.session.can('sales.price-list:create'));
  protected readonly filtered = computed(() => Object.keys(this.store.filter()).length > 0);
  protected readonly columns: readonly MepColumn<PriceListSummaryView>[] = [
    { field: 'code', header: 'Mã', sortable: true },
    { field: 'name', header: 'Tên' },
    { field: 'customerId', header: 'Khách hàng', type: 'ref', refKind: 'CUSTOMER', emptyText: 'Mọi khách hàng' },
    { field: 'validFrom', header: 'Hiệu lực từ', type: 'date', sortable: true },
    { field: 'validTo', header: 'Hiệu lực đến', type: 'date' },
    { field: 'status', header: 'Trạng thái', type: 'tag', tags: PRICE_LIST_STATUS },
  ];
  protected readonly linkOf = (row: PriceListSummaryView): string => `/sales/price-lists/${row.id}`;

  constructor() {
    this.store.load();
  }

  /** Đổi một điều kiện; `null` là bỏ điều kiện đó. */
  protected set(key: keyof PriceListFilter, value: string | null): void {
    const { [key]: before, ...others } = this.store.filter();
    if (value !== (before ?? null)) {
      this.store.setFilter(value === null ? others : ({ ...others, [key]: value } as PriceListFilter));
    }
  }
}
