import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import type { BinTransferView } from '@api/generated';
import { SessionStore } from '@core/session';
import { Lookups } from '@shared/lookups';
import { MepColumn, MepDataTable, MepFilterBar, MepLookup, MepPageHeader } from '@ui';
import { WarehouseFilter } from '../common/warehouse-filter';
import { BinTransferFilter, BinTransferStore } from './bin-transfer.store';

/** Các lần chuyển ô: ai dời hàng gì, từ đâu sang đâu, lúc nào. */
@Component({
  selector: 'mep-bin-transfers-page',
  imports: [FormsModule, RouterLink, MepDataTable, MepFilterBar, MepLookup, MepPageHeader, WarehouseFilter],
  providers: [BinTransferStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Chuyển ô">
      @if (canCreate()) {
        <a actions class="mep-button" routerLink="new">Chuyển ô</a>
      }
    </mep-page-header>
    <mep-filter-bar [searchable]="false" [active]="filtered()" (cleared)="store.setFilter({})">
      <mep-warehouse-filter [value]="store.filter().warehouseId ?? null" (valueChange)="set('warehouseId', $event)" />
      <mep-lookup
        class="mep-bins-item"
        ariaLabel="Mặt hàng"
        placeholder="Mọi mặt hàng"
        [compact]="true"
        [search]="lookups.stockedItems"
        [resolve]="resolveItem"
        [ngModel]="store.filter().itemId ?? null"
        (ngModelChange)="set('itemId', $event)"
      />
    </mep-filter-bar>
    <mep-data-table
      label="Các lần chuyển ô"
      emptyText="Chưa có lần chuyển ô nào."
      [columns]="columns"
      [rows]="store.items()"
      [totalItems]="store.totalItems()"
      [page]="store.page()"
      [size]="store.size()"
      [sort]="store.sort()"
      [loading]="store.loading()"
      [filtered]="filtered()"
      [error]="store.error()?.detail ?? null"
      (pageChange)="store.setPage($event.page, $event.size)"
      (sortChange)="store.setSort($event)"
      (retry)="store.reload()"
      (clearFilter)="store.setFilter({})"
    />
  `,
  styles: `
    .mep-bins-item {
      flex: 0 1 18rem;
    }
  `,
})
export class BinTransfersPage {
  protected readonly store = inject(BinTransferStore);
  protected readonly lookups = inject(Lookups);
  private readonly session = inject(SessionStore);

  protected readonly resolveItem = this.lookups.resolve('ITEM');
  protected readonly canCreate = computed(() => this.session.can('inventory.bin-transfer:create'));
  protected readonly filtered = computed(() => Object.keys(this.store.filter()).length > 0);
  protected readonly columns: readonly MepColumn<BinTransferView>[] = [
    { field: 'createdAt', header: 'Lúc', type: 'date', dateMode: 'datetime', sortable: true },
    { field: 'itemId', header: 'Mặt hàng', type: 'ref', refKind: 'ITEM' },
    { field: 'lotNo', header: 'Lô, serial' },
    { field: 'fromLocationId', header: 'Từ ô', type: 'ref', refKind: 'LOCATION', emptyText: 'Chưa xếp ô' },
    { field: 'toLocationId', header: 'Sang ô', type: 'ref', refKind: 'LOCATION', emptyText: 'Chưa xếp ô' },
    { field: 'quantity', header: 'Số lượng', type: 'quantity' },
    { field: 'baseUomId', header: 'ĐVT', type: 'ref', refKind: 'UOM' },
    { field: 'warehouseId', header: 'Kho', type: 'ref', refKind: 'WAREHOUSE' },
    { field: 'createdBy', header: 'Người chuyển', type: 'ref', refKind: 'USER' },
    { field: 'note', header: 'Ghi chú' },
  ];

  constructor() {
    this.store.load();
  }

  protected set(key: keyof BinTransferFilter, value: string | null): void {
    const { [key]: before = null, ...others } = this.store.filter();
    if (before !== value) {
      this.store.setFilter(value === null ? others : { ...others, [key]: value });
    }
  }
}
