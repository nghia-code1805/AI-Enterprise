import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { changeFilter } from '@shared/records';
import { MepColumn, MepMasterList, MepSelect } from '@ui';
import { CashAccounts } from '../common/cash-accounts';
import { TRANSFER_STATUS } from '../common/names';
import { TransferOrderListStore, TransferRow } from './transfer-order.store';

type Row = TransferRow & { cashText: string };

/** Các lệnh chuyển tiền: gom phiếu chi đã duyệt thành một tệp nạp lên ngân hàng. */
@Component({
  selector: 'mep-transfer-orders-page',
  imports: [FormsModule, MepMasterList, MepSelect],
  providers: [TransferOrderListStore, CashAccounts],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-master-list
      title="Lệnh chuyển tiền"
      path="/finance/transfer-orders"
      addLabel="Lập lệnh"
      createPermission="finance.transfer-order:create"
      searchHint="Tìm mã lệnh"
      emptyText="Chưa có lệnh chuyển tiền nào."
      [statuses]="statuses"
      [store]="shown"
      [columns]="columns"
    >
      <mep-select
        ariaLabel="Tài khoản chi"
        emptyLabel="Mọi tài khoản"
        [options]="accounts.everyBank()"
        [ngModel]="store.filter().cashAccountId ?? null"
        (ngModelChange)="choose($event)"
      />
    </mep-master-list>
  `,
})
export class TransferOrdersPage {
  protected readonly store = inject(TransferOrderListStore);
  protected readonly accounts = inject(CashAccounts);

  protected readonly statuses = Object.entries(TRANSFER_STATUS).map(([value, { label }]) => ({ value, label }));
  protected readonly shown = {
    ...this.store,
    items: computed<readonly Row[]>(() =>
      this.store.items().map((row) => ({ ...row, cashText: this.accounts.nameOf(row.cashAccountId) })),
    ),
  };
  protected readonly columns: readonly MepColumn<Row>[] = [
    { field: 'code', header: 'Mã lệnh', sortable: true },
    { field: 'orderDate', header: 'Ngày', type: 'date', sortable: true },
    { field: 'cashText', header: 'Tài khoản chi' },
    { field: 'kindText', header: 'Trả cho' },
    { field: 'paymentCount', header: 'Số phiếu' },
    { field: 'total', header: 'Tổng tiền', type: 'money' },
    { field: 'status', header: 'Tình trạng', type: 'tag', tags: TRANSFER_STATUS },
  ];

  constructor() {
    this.store.load();
  }

  protected choose(cashAccountId: string | null): void {
    this.store.setFilter(changeFilter(this.store.filter(), { cashAccountId: cashAccountId ?? undefined }));
  }
}
