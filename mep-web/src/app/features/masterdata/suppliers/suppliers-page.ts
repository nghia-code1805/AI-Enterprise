import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import type { SupplierView } from '@api/generated';
import type { MepColumn } from '@ui';
import { MasterList } from '../common/master-list';
import { PARTNER_STATUS, PARTNER_STATUS_OPTIONS } from '../partners/partner-status';
import { SupplierListStore } from './supplier.store';

/** Danh sách nhà cung cấp. Lọc "Chờ duyệt" là hàng chờ của người duyệt. */
@Component({
  selector: 'mep-suppliers-page',
  imports: [MasterList],
  providers: [SupplierListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-master-list
      title="Nhà cung cấp"
      path="/masterdata/suppliers"
      addLabel="Thêm nhà cung cấp"
      importKind="SUPPLIER"
      createPermission="masterdata.supplier:create"
      searchHint="Tìm mã, tên, mã số thuế"
      emptyText="Chưa có nhà cung cấp nào."
      [statuses]="statuses"
      [store]="store"
      [columns]="columns"
    />
  `,
})
export class SuppliersPage {
  protected readonly store = inject(SupplierListStore);
  protected readonly statuses = PARTNER_STATUS_OPTIONS;
  protected readonly columns: readonly MepColumn<SupplierView>[] = [
    { field: 'code', header: 'Mã', sortable: true },
    { field: 'name', header: 'Tên', sortable: true },
    { field: 'taxCode', header: 'Mã số thuế' },
    { field: 'rating', header: 'Đánh giá' },
    { field: 'status', header: 'Trạng thái', type: 'tag', tags: PARTNER_STATUS },
  ];

  constructor() {
    this.store.load();
  }
}
