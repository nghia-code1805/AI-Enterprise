import { MepColumn, MepMasterList, MepSelect } from '@ui';
import { changeFilter, MASTER_STATUS, optionsOf } from '@shared/records';
import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import type { ItemView } from '@api/generated';
import { ITEM_TYPE } from './item-names';
import { isItemType, ItemListStore } from './item.store';

const TYPE_TAGS = Object.fromEntries(
  Object.entries(ITEM_TYPE).map(([type, label]) => [type, { label, tone: 'neutral' as const }]),
);

/** Danh sách mặt hàng, lọc thêm được theo loại. */
@Component({
  selector: 'mep-items-page',
  imports: [FormsModule, MepMasterList, MepSelect],
  providers: [ItemListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-master-list
      title="Mặt hàng"
      path="/masterdata/items"
      addLabel="Thêm mặt hàng"
      importKind="ITEM"
      createPermission="masterdata.item:create"
      searchHint="Tìm mã, tên"
      emptyText="Chưa có mặt hàng nào."
      [store]="store"
      [columns]="columns"
    >
      <mep-select
        ariaLabel="Loại mặt hàng"
        emptyLabel="Mọi loại"
        [options]="types"
        [ngModel]="store.filter().itemType ?? null"
        (ngModelChange)="setType($event)"
      />
    </mep-master-list>
  `,
})
export class ItemsPage {
  protected readonly store = inject(ItemListStore);
  protected readonly types = optionsOf(ITEM_TYPE);
  protected readonly columns: readonly MepColumn<ItemView>[] = [
    { field: 'code', header: 'Mã', sortable: true },
    { field: 'name', header: 'Tên', sortable: true },
    { field: 'itemType', header: 'Loại', type: 'tag', tags: TYPE_TAGS },
    { field: 'baseUomId', header: 'Đơn vị cơ sở', type: 'ref', refKind: 'UOM' },
    { field: 'status', header: 'Trạng thái', type: 'tag', tags: MASTER_STATUS },
  ];

  constructor() {
    this.store.load();
  }

  protected setType(value: string | null): void {
    this.store.setFilter(changeFilter(this.store.filter(), { itemType: isItemType(value) ? value : undefined }));
  }
}
