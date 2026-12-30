import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import type { StockCountSummaryView } from '@api/generated';
import { SessionStore } from '@core/session';
import { Lookups } from '@shared/lookups';
import { MepColumn, MepDocumentList, MepLookup, MepPageHeader } from '@ui';
import { CountListStore } from './count.store';

/** Danh sách biên bản kiểm kê. */
@Component({
  selector: 'mep-counts-page',
  imports: [FormsModule, RouterLink, MepDocumentList, MepLookup, MepPageHeader],
  providers: [CountListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Kiểm kê kho">
      @if (canCreate()) {
        <a actions class="mep-button" routerLink="new">Lập biên bản kiểm kê</a>
      }
    </mep-page-header>
    <mep-document-list
      #list
      label="Kiểm kê kho"
      placeholder="Tìm số biên bản, ghi chú"
      dateLabel="Ngày kiểm kê"
      emptyText="Chưa có biên bản kiểm kê nào trong khoảng ngày này."
      [store]="store"
      [columns]="columns()"
      [rowLink]="linkOf"
    >
      <mep-lookup
        class="mep-counts-warehouse"
        ariaLabel="Kho"
        placeholder="Mọi kho"
        [compact]="true"
        [search]="lookups.warehouses"
        [resolve]="resolveWarehouse"
        [ngModel]="store.filter().warehouseId ?? null"
        (ngModelChange)="list.set('warehouseId', $event)"
      />
    </mep-document-list>
  `,
  styles: `
    .mep-counts-warehouse {
      flex: 0 1 16rem;
    }
  `,
})
export class CountsPage {
  protected readonly store = inject(CountListStore);
  protected readonly lookups = inject(Lookups);
  private readonly session = inject(SessionStore);

  protected readonly resolveWarehouse = this.lookups.resolve('WAREHOUSE');
  protected readonly canCreate = computed(() => this.session.can('inventory.stock-count:create'));
  protected readonly columns = computed<readonly MepColumn<StockCountSummaryView>[]>(() => [
    { field: 'docNo', header: 'Số', sortable: true, emptyText: 'Chưa có số' },
    { field: 'docDate', header: 'Ngày', type: 'date', sortable: true },
    { field: 'warehouseId', header: 'Kho', type: 'ref', refKind: 'WAREHOUSE' },
    { field: 'note', header: 'Ghi chú' },
    ...(this.session.can('inventory.cost:read')
      ? ([
          { field: 'shortageTotal', header: 'Giá trị thiếu', type: 'money' },
          { field: 'surplusTotal', header: 'Giá trị thừa', type: 'money' },
        ] as const)
      : []),
    { field: 'status', header: 'Trạng thái', type: 'status' },
  ]);
  protected readonly linkOf = (row: StockCountSummaryView): string => `/inventory/counts/${row.id}`;

  constructor() {
    this.store.load();
  }
}
