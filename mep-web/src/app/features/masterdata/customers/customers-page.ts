import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import type { CustomerView } from '@api/generated';
import type { MepColumn } from '@ui';
import { MasterList } from '../common/master-list';
import { PARTNER_STATUS, PARTNER_STATUS_OPTIONS } from '../partners/partner-status';
import { CustomerListStore } from './customer.store';

/** Danh sách khách hàng. Lọc "Chờ duyệt" là hàng chờ của người duyệt. */
@Component({
  selector: 'mep-customers-page',
  imports: [MasterList],
  providers: [CustomerListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-master-list
      title="Khách hàng"
      path="/masterdata/customers"
      addLabel="Thêm khách hàng"
      importKind="CUSTOMER"
      createPermission="masterdata.customer:create"
      searchHint="Tìm mã, tên, mã số thuế"
      emptyText="Chưa có khách hàng nào."
      [statuses]="statuses"
      [store]="store"
      [columns]="columns"
    />
  `,
})
export class CustomersPage {
  protected readonly store = inject(CustomerListStore);
  protected readonly statuses = PARTNER_STATUS_OPTIONS;
  protected readonly columns: readonly MepColumn<CustomerView>[] = [
    { field: 'code', header: 'Mã', sortable: true },
    { field: 'name', header: 'Tên', sortable: true },
    { field: 'taxCode', header: 'Mã số thuế' },
    { field: 'creditLimit', header: 'Hạn mức công nợ', type: 'money' },
    { field: 'status', header: 'Trạng thái', type: 'tag', tags: PARTNER_STATUS },
  ];

  constructor() {
    this.store.load();
  }
}
