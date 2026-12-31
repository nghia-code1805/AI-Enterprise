import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import type { ClearingStatus } from '@api/generated';
import { MepColumn, MepDataTable, MepFilterBar, MepSelect } from '@ui';
import { changeFilter } from '../common/filters';
import { CLEARING_STATUS } from '../common/names';
import { ClearingListStore, ClearingRow } from './open-item.store';

/** Các lần khớp công nợ: tự khớp, khớp tay, bù trừ. */
@Component({
  selector: 'mep-clearing-list',
  imports: [FormsModule, MepDataTable, MepFilterBar, MepSelect],
  providers: [ClearingListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-filter-bar [searchable]="false" [active]="filtered()" (cleared)="store.setFilter({})">
      <mep-select
        ariaLabel="Tình trạng"
        emptyLabel="Mọi tình trạng"
        [options]="statuses"
        [ngModel]="store.filter().status ?? null"
        (ngModelChange)="setStatus($event)"
      />
    </mep-filter-bar>
    <mep-data-table
      label="Các lần khớp công nợ"
      emptyText="Chưa có lần khớp nào."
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
export class ClearingList {
  protected readonly store = inject(ClearingListStore);
  protected readonly statuses = Object.entries(CLEARING_STATUS).map(([value, { label }]) => ({ value, label }));
  protected readonly filtered = computed(() => Object.keys(this.store.filter()).length > 0);
  protected readonly columns: readonly MepColumn<ClearingRow>[] = [
    { field: 'createdAt', header: 'Lúc', type: 'date', dateMode: 'datetime', sortable: true },
    { field: 'kindText', header: 'Cách khớp' },
    { field: 'partnerId', header: 'Đối tượng', type: 'ref', refKind: ({ partnerType }) => partnerType },
    { field: 'accountCode', header: 'Tài khoản' },
    { field: 'amount', header: 'Số tiền', type: 'money' },
    { field: 'note', header: 'Ghi chú' },
    { field: 'status', header: 'Tình trạng', type: 'tag', tags: CLEARING_STATUS },
  ];
  protected readonly linkOf = ({ id }: ClearingRow): string => `/accounting/open-items/clearings/${id}`;

  constructor() {
    this.store.load();
  }

  protected setStatus(status: ClearingStatus | null): void {
    changeFilter(this.store, { status });
  }
}
