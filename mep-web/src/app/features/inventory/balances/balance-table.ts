import { ChangeDetectionStrategy, Component, computed, inject, input, Signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Lookups } from '@shared/lookups';
import { MepColumn, MepDataTable, MepFilterBar, MepLookup } from '@ui';
import type { BalanceFilter } from './balance.store';

/** Phần của kho dữ liệu mà bảng tồn dùng. */
interface BalanceListStore<T> {
  items: Signal<readonly T[]>;
  totalItems: Signal<number>;
  page: Signal<number>;
  size: Signal<number>;
  loading: Signal<boolean>;
  error: Signal<{ detail: string } | null>;
  filter: Signal<BalanceFilter>;
  reload(): void;
  setPage(page: number, size?: number): void;
  setFilter(filter: BalanceFilter): void;
}

/** Bảng tồn kho kèm ô tìm mặt hàng và bộ lọc theo kho, dùng cho cả hai cách xem. */
@Component({
  selector: 'mep-balance-table',
  imports: [FormsModule, MepDataTable, MepFilterBar, MepLookup],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-filter-bar
      placeholder="Tìm mã, tên mặt hàng"
      [search]="store().filter().q ?? null"
      [active]="filtered()"
      (searchChange)="set('q', $event)"
      (cleared)="store().setFilter({})"
    >
      <mep-lookup
        class="mep-balance-warehouse"
        ariaLabel="Kho"
        placeholder="Mọi kho"
        [compact]="true"
        [search]="lookups.warehouses"
        [resolve]="resolveWarehouse"
        [ngModel]="store().filter().warehouseId ?? null"
        (ngModelChange)="set('warehouseId', $event)"
      />
    </mep-filter-bar>
    <mep-data-table
      emptyText="Chưa có hàng nào trong kho."
      [label]="label()"
      [columns]="columns()"
      [rows]="store().items()"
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
  styles: `
    .mep-balance-warehouse {
      flex: 0 1 16rem;
    }
  `,
})
export class BalanceTable<T extends object> {
  readonly store = input.required<BalanceListStore<T>>();
  readonly columns = input.required<readonly MepColumn<T>[]>();
  readonly label = input.required<string>();

  protected readonly lookups = inject(Lookups);
  protected readonly resolveWarehouse = this.lookups.resolve('WAREHOUSE');
  protected readonly filtered = computed(() => Object.keys(this.store().filter()).length > 0);

  protected set(key: keyof BalanceFilter, value: string | null): void {
    const { [key]: before = null, ...others } = this.store().filter();
    if (before !== value) {
      this.store().setFilter(value === null ? others : { ...others, [key]: value });
    }
  }
}
