import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import type { RfqStatus, RfqSummaryView } from '@api/generated';
import { SessionStore } from '@core/session';
import { MepColumn, MepDataTable, MepFilterBar, MepOption, MepPageHeader, MepSelect } from '@ui';
import { RFQ_STATUS } from '../common/names';
import { RfqFilter, RfqListStore } from './rfq.store';

const STATUSES: readonly MepOption[] = Object.entries(RFQ_STATUS).map(([value, { label }]) => ({ value, label }));

/** Danh sách yêu cầu báo giá. */
@Component({
  selector: 'mep-rfqs-page',
  imports: [FormsModule, RouterLink, MepDataTable, MepFilterBar, MepPageHeader, MepSelect],
  providers: [RfqListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Yêu cầu báo giá">
      @if (canCreate()) {
        <a actions class="mep-button" routerLink="new">Lập yêu cầu báo giá</a>
      }
    </mep-page-header>
    <mep-filter-bar
      placeholder="Tìm mã, diễn giải"
      [search]="store.filter().q ?? null"
      [active]="filtered()"
      (searchChange)="find($event)"
      (cleared)="store.setFilter({})"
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
      label="Yêu cầu báo giá"
      emptyText="Chưa có yêu cầu báo giá nào."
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
})
export class RfqsPage {
  protected readonly store = inject(RfqListStore);
  private readonly session = inject(SessionStore);

  protected readonly statuses = STATUSES;
  protected readonly canCreate = computed(() => this.session.can('purchasing.rfq:create'));
  protected readonly filtered = computed(() => Object.keys(this.store.filter()).length > 0);
  protected readonly columns: readonly MepColumn<RfqSummaryView>[] = [
    { field: 'code', header: 'Mã', sortable: true },
    { field: 'description', header: 'Diễn giải' },
    { field: 'orgUnitId', header: 'Đơn vị', type: 'ref', refKind: 'ORG_UNIT' },
    { field: 'responseDue', header: 'Hạn trả lời', type: 'date', sortable: true },
    { field: 'selectedSupplierId', header: 'Nơi được chọn', type: 'ref', refKind: 'SUPPLIER' },
    { field: 'status', header: 'Trạng thái', type: 'tag', tags: RFQ_STATUS },
  ];
  protected readonly linkOf = (row: RfqSummaryView): string => `/purchasing/rfqs/${row.id}`;

  constructor() {
    this.store.load();
  }

  protected find(q: string | null): void {
    const { status } = this.store.filter();
    this.set(q, status ?? null);
  }

  protected setStatus(status: RfqStatus | null): void {
    this.set(this.store.filter().q ?? null, status);
  }

  private set(q: string | null, status: RfqStatus | null): void {
    const filter: RfqFilter = { ...(q === null ? {} : { q }), ...(status === null ? {} : { status }) };
    this.store.setFilter(filter);
  }
}
