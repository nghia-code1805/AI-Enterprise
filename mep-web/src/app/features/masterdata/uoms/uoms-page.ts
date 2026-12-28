import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import type { UomView } from '@api/generated';
import type { MepColumn } from '@ui';
import { MasterList } from '../common/master-list';
import { MASTER_STATUS } from '../common/master-status';
import { UomListStore } from './uom.store';

/** Danh sách đơn vị tính. */
@Component({
  selector: 'mep-uoms-page',
  imports: [MasterList],
  providers: [UomListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-master-list
      title="Đơn vị tính"
      path="/masterdata/uoms"
      addLabel="Thêm đơn vị tính"
      createPermission="masterdata.uom:create"
      searchHint="Tìm mã, tên"
      emptyText="Chưa có đơn vị tính nào."
      [store]="store"
      [columns]="columns"
    />
  `,
})
export class UomsPage {
  protected readonly store = inject(UomListStore);
  protected readonly columns: readonly MepColumn<UomView>[] = [
    { field: 'code', header: 'Mã', sortable: true },
    { field: 'name', header: 'Tên', sortable: true },
    { field: 'decimals', header: 'Số chữ số lẻ' },
    { field: 'status', header: 'Trạng thái', type: 'tag', tags: MASTER_STATUS },
  ];

  constructor() {
    this.store.load();
  }
}
