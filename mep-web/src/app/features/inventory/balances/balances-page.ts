import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { Router } from '@angular/router';
import type { StockBalanceView, StockLocationBalanceView } from '@api/generated';
import { SessionStore } from '@core/session';
import { MepColumn, MepPageHeader, MepTab, MepTabs } from '@ui';
import { BalanceTable } from './balance-table';
import { LocationBalanceStore, WarehouseBalanceStore } from './balance.store';

const TABS: readonly MepTab[] = [
  { key: 'warehouse', label: 'Theo kho' },
  { key: 'location', label: 'Theo ô và lô' },
];

/** Tồn theo kho: có, đang giữ cho đơn, còn dùng được. Giá trị chỉ hiện khi có quyền xem giá vốn. */
@Component({
  selector: 'mep-warehouse-balances',
  imports: [BalanceTable],
  providers: [WarehouseBalanceStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<mep-balance-table label="Tồn theo kho" [store]="store" [columns]="columns()" />`,
})
export class WarehouseBalances {
  protected readonly store = inject(WarehouseBalanceStore);
  private readonly session = inject(SessionStore);
  protected readonly columns = computed<readonly MepColumn<StockBalanceView>[]>(() => [
    { field: 'itemId', header: 'Mặt hàng', type: 'ref', refKind: 'ITEM' },
    { field: 'warehouseId', header: 'Kho', type: 'ref', refKind: 'WAREHOUSE' },
    { field: 'baseUomId', header: 'ĐVT', type: 'ref', refKind: 'UOM' },
    { field: 'quantity', header: 'Tồn', type: 'quantity' },
    { field: 'reservedQuantity', header: 'Đang giữ', type: 'quantity' },
    { field: 'availableQuantity', header: 'Còn dùng được', type: 'quantity' },
    ...(this.session.can('inventory.cost:read') ? [{ field: 'value', header: 'Giá trị', type: 'money' } as const] : []),
    { field: 'lastMoveAt', header: 'Biến động gần nhất', type: 'date', dateMode: 'datetime' },
  ]);

  constructor() {
    this.store.load();
  }
}

/** Tồn theo từng ô, từng lô. */
@Component({
  selector: 'mep-location-balances',
  imports: [BalanceTable],
  providers: [LocationBalanceStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<mep-balance-table label="Tồn theo ô và lô" [store]="store" [columns]="columns" />`,
})
export class LocationBalances {
  protected readonly store = inject(LocationBalanceStore);
  protected readonly columns: readonly MepColumn<StockLocationBalanceView>[] = [
    { field: 'itemId', header: 'Mặt hàng', type: 'ref', refKind: 'ITEM' },
    { field: 'warehouseId', header: 'Kho', type: 'ref', refKind: 'WAREHOUSE' },
    { field: 'locationId', header: 'Ô', type: 'ref', refKind: 'LOCATION', emptyText: 'Chưa xếp ô' },
    { field: 'lotNo', header: 'Lô, serial' },
    { field: 'expiryDate', header: 'Hạn dùng', type: 'date' },
    { field: 'baseUomId', header: 'ĐVT', type: 'ref', refKind: 'UOM' },
    { field: 'quantity', header: 'Tồn', type: 'quantity' },
  ];

  constructor() {
    this.store.load();
  }
}

/** Tra tồn kho, xem được ở mọi kho (TK-260). */
@Component({
  selector: 'mep-balances-page',
  imports: [LocationBalances, MepPageHeader, MepTabs, WarehouseBalances],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Tồn kho" />
    <mep-tabs label="Cách xem tồn kho" [tabs]="tabs" [active]="active()" (activeChange)="open($event)" />
    <section role="tabpanel" [id]="'panel-' + active()" [attr.aria-labelledby]="'tab-' + active()">
      @if (active() === 'location') {
        <mep-location-balances />
      } @else {
        <mep-warehouse-balances />
      }
    </section>
  `,
})
export class BalancesPage {
  /** Từ `?tab=`. */
  readonly tab = input<string>();
  private readonly router = inject(Router);

  protected readonly tabs = TABS;
  protected readonly active = computed(() => (this.tab() === 'location' ? 'location' : 'warehouse'));

  /** Giữ chữ đang tìm và kho đang chọn; số trang của cách xem kia thì bỏ. */
  protected open(tab: string): void {
    void this.router.navigate([], {
      queryParams: { tab, page: null, size: null },
      queryParamsHandling: 'merge',
      replaceUrl: true,
    });
  }
}
