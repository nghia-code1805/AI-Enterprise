import { ChangeDetectionStrategy, Component, computed, inject, input, Signal } from '@angular/core';
import type { ExpiringLot, LowStockItem } from '@api/generated';
import { MepColumn, MepDataTable, MepFilterBar } from '@ui';
import { WarehouseFilter } from '../common/warehouse-filter';
import { AlertFilter, ExpiringLotStore, LowStockStore } from './alert.store';

/** Phần của kho dữ liệu mà bảng cảnh báo dùng. */
interface AlertListStore {
  totalItems: Signal<number>;
  page: Signal<number>;
  size: Signal<number>;
  loading: Signal<boolean>;
  error: Signal<{ detail: string } | null>;
  filter: Signal<AlertFilter>;
  reload(): void;
  setPage(page: number, size: number): void;
  setFilter(filter: AlertFilter): void;
}

/** Bảng cảnh báo có bộ lọc theo kho, dùng chung cho tồn thấp và lô sắp hết hạn. */
@Component({
  selector: 'mep-alert-table',
  imports: [MepDataTable, MepFilterBar, WarehouseFilter],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-filter-bar [searchable]="false" [active]="filtered()" (cleared)="store().setFilter({})">
      <mep-warehouse-filter [value]="store().filter().warehouseId ?? null" (valueChange)="setWarehouse($event)" />
    </mep-filter-bar>
    <mep-data-table
      [label]="label()"
      [emptyText]="emptyText()"
      [columns]="columns()"
      [rows]="rows()"
      [totalItems]="store().totalItems()"
      [page]="store().page()"
      [size]="store().size()"
      [loading]="store().loading()"
      [filtered]="filtered()"
      [error]="store().error()?.detail ?? null"
      (pageChange)="store().setPage($event.page, $event.size)"
      (retry)="store().reload()"
      (clearFilter)="store().setFilter({})"
    />
  `,
})
export class AlertTable<T extends object> {
  readonly store = input.required<AlertListStore>();
  readonly rows = input.required<readonly T[]>();
  readonly columns = input.required<readonly MepColumn<T>[]>();
  readonly label = input.required<string>();
  readonly emptyText = input.required<string>();

  protected readonly filtered = computed(() => this.store().filter().warehouseId !== undefined);

  protected setWarehouse(warehouseId: string | null): void {
    if (warehouseId !== (this.store().filter().warehouseId ?? null)) {
      this.store().setFilter(warehouseId === null ? {} : { warehouseId });
    }
  }
}

@Component({
  selector: 'mep-low-stock',
  imports: [AlertTable],
  providers: [LowStockStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-alert-table
      label="Mặt hàng sắp hết"
      emptyText="Không có mặt hàng nào dưới mức tối thiểu."
      [store]="store"
      [rows]="store.items()"
      [columns]="columns"
    />
  `,
})
export class LowStock {
  protected readonly store = inject(LowStockStore);
  protected readonly columns: readonly MepColumn<LowStockItem>[] = [
    { field: 'itemId', header: 'Mặt hàng', type: 'ref', refKind: 'ITEM' },
    { field: 'warehouseId', header: 'Kho', type: 'ref', refKind: 'WAREHOUSE' },
    { field: 'uomId', header: 'ĐVT', type: 'ref', refKind: 'UOM' },
    { field: 'onHand', header: 'Tồn', type: 'quantity' },
    { field: 'reserved', header: 'Đang giữ', type: 'quantity' },
    { field: 'available', header: 'Còn dùng được', type: 'quantity' },
    { field: 'minQuantity', header: 'Tối thiểu', type: 'quantity' },
    { field: 'shortage', header: 'Thiếu', type: 'quantity' },
    { field: 'expiredQuantity', header: 'Đã hết hạn', type: 'quantity' },
  ];

  constructor() {
    this.store.load();
  }
}

type LotRow = ExpiringLot & { left: string };

/** "Còn 12 ngày", "Hết hạn hôm nay", "Quá hạn 3 ngày". */
export function daysLeftText(days: number): string {
  return days === 0
    ? 'Hết hạn hôm nay'
    : days > 0
      ? `Còn ${String(days)} ngày`
      : `Quá hạn ${String(Math.abs(days))} ngày`;
}

@Component({
  selector: 'mep-expiring-lots',
  imports: [AlertTable],
  providers: [ExpiringLotStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-alert-table
      label="Lô sắp hết hạn"
      emptyText="Không có lô nào sắp hết hạn dùng."
      [store]="store"
      [rows]="rows()"
      [columns]="columns"
    />
  `,
})
export class ExpiringLots {
  protected readonly store = inject(ExpiringLotStore);
  protected readonly rows = computed<readonly LotRow[]>(() =>
    this.store.items().map((lot) => ({ ...lot, left: daysLeftText(lot.daysLeft) })),
  );
  protected readonly columns: readonly MepColumn<LotRow>[] = [
    { field: 'itemId', header: 'Mặt hàng', type: 'ref', refKind: 'ITEM' },
    { field: 'lotNo', header: 'Lô' },
    { field: 'expiryDate', header: 'Hạn dùng', type: 'date' },
    { field: 'left', header: 'Còn lại' },
    { field: 'quantity', header: 'Tồn', type: 'quantity' },
    { field: 'uomId', header: 'ĐVT', type: 'ref', refKind: 'UOM' },
    { field: 'warehouseId', header: 'Kho', type: 'ref', refKind: 'WAREHOUSE' },
  ];

  constructor() {
    this.store.load();
  }
}
