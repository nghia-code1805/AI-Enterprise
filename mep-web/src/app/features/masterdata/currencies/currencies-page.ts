import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import type { CurrencyView } from '@api/generated';
import type { MepColumn } from '@ui';
import { MasterList } from '../common/master-list';
import { MASTER_STATUS } from '../common/master-status';
import { CurrencyListStore } from './currency.store';

/** Danh sách ngoại tệ; bấm một dòng để xem và nhập tỷ giá. Đồng Việt Nam là tiền ghi sổ nên không có ở đây. */
@Component({
  selector: 'mep-currencies-page',
  imports: [MasterList],
  providers: [CurrencyListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-master-list
      title="Ngoại tệ"
      path="/masterdata/currencies"
      addLabel="Thêm ngoại tệ"
      createPermission="masterdata.currency:create"
      emptyText="Chưa có ngoại tệ nào. Sổ sách ghi bằng đồng Việt Nam."
      [store]="store"
      [columns]="columns"
    />
  `,
})
export class CurrenciesPage {
  protected readonly store = inject(CurrencyListStore);
  protected readonly columns: readonly MepColumn<CurrencyView>[] = [
    { field: 'code', header: 'Mã', sortable: true },
    { field: 'name', header: 'Tên', sortable: true },
    { field: 'minorUnits', header: 'Số chữ số lẻ' },
    { field: 'status', header: 'Trạng thái', type: 'tag', tags: MASTER_STATUS },
  ];

  constructor() {
    this.store.load();
  }
}
