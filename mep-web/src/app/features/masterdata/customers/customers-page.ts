import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import type { CustomerView } from '@api/generated';
import { SessionStore } from '@core/session';
import { MepColumn, MepDataTable, MepFilterBar, MepPageHeader, MepSelect } from '@ui';
import { CustomerFilter, CustomerListStore } from './customer.store';
import { CUSTOMER_STATUS, CUSTOMER_STATUS_OPTIONS, isCustomerStatus } from './customer-status';

/** Danh sách khách hàng. Bộ lọc, trang và thứ tự nằm trên địa chỉ trang nên gửi liên kết hay bấm Lùi đều giữ nguyên. */
@Component({
  selector: 'mep-customers-page',
  imports: [FormsModule, RouterLink, MepDataTable, MepFilterBar, MepPageHeader, MepSelect],
  providers: [CustomerListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Khách hàng">
      @if (canCreate()) {
        <a actions class="mep-button" routerLink="new">Thêm khách hàng</a>
      }
    </mep-page-header>
    <mep-filter-bar
      placeholder="Tìm mã, tên, mã số thuế"
      [search]="store.filter().q ?? null"
      [active]="filtered()"
      (searchChange)="setSearch($event)"
      (cleared)="clear()"
    >
      <mep-select
        ariaLabel="Trạng thái"
        emptyLabel="Mọi trạng thái"
        [options]="statuses"
        [ngModel]="store.filter().status ?? null"
        (ngModelChange)="setStatus($event)"
      />
    </mep-filter-bar>
    <mep-data-table
      label="Khách hàng"
      emptyText="Chưa có khách hàng nào."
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
  `,
})
export class CustomersPage {
  protected readonly store = inject(CustomerListStore);
  private readonly session = inject(SessionStore);

  protected readonly statuses = CUSTOMER_STATUS_OPTIONS;
  protected readonly canCreate = computed(() => this.session.can('masterdata.customer:create'));
  protected readonly filtered = computed(() => Object.keys(this.store.filter()).length > 0);
  protected readonly columns: readonly MepColumn<CustomerView>[] = [
    { field: 'code', header: 'Mã', sortable: true },
    { field: 'name', header: 'Tên', sortable: true },
    { field: 'taxCode', header: 'Mã số thuế' },
    { field: 'creditLimit', header: 'Hạn mức công nợ', type: 'money' },
    { field: 'status', header: 'Trạng thái', type: 'tag', tags: CUSTOMER_STATUS },
  ];
  protected readonly linkOf = (row: CustomerView): string => `/masterdata/customers/${row.id}`;

  constructor() {
    this.store.load();
  }

  protected setSearch(q: string | null): void {
    const { status } = this.store.filter();
    this.apply(q ?? undefined, status);
  }

  protected setStatus(value: string | null): void {
    const { q } = this.store.filter();
    this.apply(q, value ?? undefined);
  }

  protected clear(): void {
    this.store.setFilter({});
  }

  private apply(q: string | undefined, status: string | undefined): void {
    const filter: CustomerFilter = {
      ...(q === undefined ? {} : { q }),
      ...(isCustomerStatus(status) ? { status } : {}),
    };
    this.store.setFilter(filter);
  }
}
