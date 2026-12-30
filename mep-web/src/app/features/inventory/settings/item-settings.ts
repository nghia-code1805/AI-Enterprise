import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { ItemWarehouseSettingView } from '@api/generated';
import { SessionStore } from '@core/session';
import { Lookups } from '@shared/lookups';
import { MepColumn, MepDataTable, MepField, MepFilterBar, MepLookup } from '@ui';
import { WarehouseFilter } from '../common/warehouse-filter';
import { ItemSettingFilter, ItemSettingListStore, settingId } from './item-setting.store';

type Row = ItemWarehouseSettingView & { warning: string | null };

const pathOf = (warehouseId: string, itemId: string): string =>
  `/inventory/settings/items/${settingId(warehouseId, itemId)}`;

/** Danh sách cấu hình theo mặt hàng và kho; bấm một dòng để sửa, hoặc chọn kho và mặt hàng để khai mới. */
@Component({
  selector: 'mep-item-settings',
  imports: [ReactiveFormsModule, RouterLink, MepDataTable, MepField, MepFilterBar, MepLookup, WarehouseFilter],
  providers: [ItemSettingListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (canUpdate()) {
      <form class="mep-setting-open" [formGroup]="target" novalidate (ngSubmit)="open()">
        <mep-field label="Kho" [control]="target.controls.warehouseId">
          <mep-lookup
            formControlName="warehouseId"
            placeholder="Gõ mã hoặc tên kho"
            [search]="lookups.warehouses"
            [resolve]="resolveWarehouse"
          />
        </mep-field>
        <mep-field label="Mặt hàng" [control]="target.controls.itemId">
          <mep-lookup
            formControlName="itemId"
            placeholder="Gõ mã hoặc tên mặt hàng"
            [search]="lookups.stockedItems"
            [resolve]="resolveItem"
          />
        </mep-field>
        <button type="submit" class="mep-button">Khai cho mặt hàng này</button>
        @if (canImport()) {
          <a class="mep-button mep-button-secondary" routerLink="/imports/new/ITEM_WAREHOUSE_SETTING">Nhập từ tệp</a>
        }
      </form>
    }
    <mep-filter-bar
      placeholder="Tìm mã, tên mặt hàng"
      [search]="store.filter().q ?? null"
      [active]="filtered()"
      (searchChange)="set('q', $event)"
      (cleared)="store.setFilter({})"
    >
      <mep-warehouse-filter [value]="store.filter().warehouseId ?? null" (valueChange)="set('warehouseId', $event)" />
    </mep-filter-bar>
    <mep-data-table
      label="Ô cố định và tồn tối thiểu"
      emptyText="Chưa khai mặt hàng nào."
      [columns]="columns"
      [rows]="rows()"
      [totalItems]="store.totalItems()"
      [page]="store.page()"
      [size]="store.size()"
      [loading]="store.loading()"
      [filtered]="filtered()"
      [rowLink]="linkOf()"
      [error]="store.error()?.detail ?? null"
      (pageChange)="store.setPage($event.page, $event.size)"
      (retry)="store.reload()"
      (clearFilter)="store.setFilter({})"
    />
  `,
  styles: `
    .mep-setting-open {
      display: flex;
      flex-wrap: wrap;
      align-items: start;
      gap: 0.75rem;
      margin-bottom: 0.5rem;
    }
    /* Ngang hàng với ô nhập, dưới dòng nhãn. */
    .mep-setting-open > .mep-button {
      margin-top: 1.4rem;
    }
    .mep-setting-open mep-field {
      flex: 0 1 18rem;
    }
  `,
})
export class ItemSettings {
  protected readonly store = inject(ItemSettingListStore);
  protected readonly lookups = inject(Lookups);
  private readonly session = inject(SessionStore);
  private readonly router = inject(Router);

  protected readonly resolveWarehouse = this.lookups.resolve('WAREHOUSE');
  protected readonly resolveItem = this.lookups.resolve('ITEM');
  protected readonly canUpdate = computed(() => this.session.can('inventory.item-setting:update'));
  protected readonly canImport = computed(() => this.session.can('platform.import-batch:create'));
  protected readonly filtered = computed(() => Object.keys(this.store.filter()).length > 0);
  /** Chọn xong thì mở trang khai; form này không giữ gì để mất nên không tính là thay đổi chưa lưu. */
  protected readonly target = new FormGroup({
    warehouseId: new FormControl<string | null>(null, Validators.required),
    itemId: new FormControl<string | null>(null, Validators.required),
  });
  protected readonly columns: readonly MepColumn<Row>[] = [
    { field: 'itemId', header: 'Mặt hàng', type: 'ref', refKind: 'ITEM' },
    { field: 'warehouseId', header: 'Kho', type: 'ref', refKind: 'WAREHOUSE' },
    { field: 'fixedLocationId', header: 'Ô cố định', type: 'ref', refKind: 'LOCATION' },
    { field: 'minQuantity', header: 'Tồn tối thiểu', type: 'quantity' },
    { field: 'warning', header: 'Báo trước hạn dùng' },
  ];
  protected readonly rows = computed<readonly Row[]>(() =>
    this.store.items().map((row) => ({
      ...row,
      warning: row.expiryWarningDays === null ? null : `${String(row.expiryWarningDays)} ngày`,
    })),
  );
  protected readonly linkOf = computed(() => {
    const canUpdate = this.canUpdate();
    return (row: Row): string | null => (canUpdate ? pathOf(row.warehouseId, row.itemId) : null);
  });

  constructor() {
    this.store.load();
  }

  protected open(): void {
    const { warehouseId, itemId } = this.target.getRawValue();
    if (warehouseId === null || itemId === null) {
      this.target.markAllAsTouched();
      return;
    }
    void this.router.navigateByUrl(pathOf(warehouseId, itemId));
  }

  protected set(key: keyof ItemSettingFilter, value: string | null): void {
    const { [key]: before = null, ...others } = this.store.filter();
    if (before !== value) {
      this.store.setFilter(value === null ? others : { ...others, [key]: value });
    }
  }
}
