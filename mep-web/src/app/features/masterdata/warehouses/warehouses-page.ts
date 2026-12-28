import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import type { WarehouseView } from '@api/generated';
import type { MepColumn } from '@ui';
import { MasterList } from '../common/master-list';
import { MASTER_STATUS } from '../common/master-status';
import { WAREHOUSE_TYPE } from './warehouse-names';
import { WarehouseListStore } from './warehouse.store';

const TYPE_TAGS = Object.fromEntries(
  Object.entries(WAREHOUSE_TYPE).map(([type, label]) => [type, { label, tone: 'neutral' as const }]),
);

/** Danh sách kho. */
@Component({
  selector: 'mep-warehouses-page',
  imports: [MasterList],
  providers: [WarehouseListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-master-list
      title="Kho"
      path="/masterdata/warehouses"
      addLabel="Thêm kho"
      importKind="WAREHOUSE"
      createPermission="masterdata.warehouse:create"
      searchHint="Tìm mã, tên"
      emptyText="Chưa có kho nào."
      [store]="store"
      [columns]="columns"
    />
  `,
})
export class WarehousesPage {
  protected readonly store = inject(WarehouseListStore);
  protected readonly columns: readonly MepColumn<WarehouseView>[] = [
    { field: 'code', header: 'Mã', sortable: true },
    { field: 'name', header: 'Tên', sortable: true },
    { field: 'warehouseType', header: 'Loại', type: 'tag', tags: TYPE_TAGS },
    { field: 'orgUnitId', header: 'Đơn vị', type: 'ref', refKind: 'ORG_UNIT' },
    { field: 'status', header: 'Trạng thái', type: 'tag', tags: MASTER_STATUS },
  ];

  constructor() {
    this.store.load();
  }
}
