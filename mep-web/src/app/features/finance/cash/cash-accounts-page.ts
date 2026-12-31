import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ApiClient } from '@api/api-client';
import type { CashAccountView, CashBalanceView } from '@api/generated';
import { relatedData } from '@core/state';
import { changeFilter, MASTER_STATUS, optionsOf } from '@shared/records';
import { MepColumn, MepMasterList, MepOption, MepSelect } from '@ui';
import { cashBalances } from '../common/cash-accounts';
import { CASH_KIND } from '../common/names';
import { CashAccountListStore } from './cash-account.store';

type Row = CashAccountView & { kindText: string; balance: string | null; note: string };

/** Danh sách quỹ với số dư theo sổ cái tới hết hôm nay. */
@Component({
  selector: 'mep-cash-accounts-page',
  imports: [FormsModule, MepMasterList, MepSelect],
  providers: [CashAccountListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-master-list
      title="Quỹ"
      path="/finance/cash-accounts"
      addLabel="Thêm quỹ"
      createPermission="finance.cash-account:create"
      searchHint="Tìm mã, tên quỹ"
      emptyText="Chưa có quỹ nào. Thêm quỹ tiền mặt và từng tài khoản ngân hàng của doanh nghiệp."
      [store]="shown"
      [columns]="columns"
    >
      <mep-select
        ariaLabel="Loại quỹ"
        emptyLabel="Mọi loại"
        [options]="kinds"
        [ngModel]="store.filter().kind ?? null"
        (ngModelChange)="setKind($event)"
      />
    </mep-master-list>
    @if (balances.failed()) {
      <p class="mep-note" role="alert">
        Chưa tải được số dư.
        <button type="button" class="mep-link-button" (click)="balances.reload()">Thử lại</button>
      </p>
    }
  `,
})
export class CashAccountsPage {
  protected readonly store = inject(CashAccountListStore);
  private readonly api = inject(ApiClient);

  protected readonly kinds: readonly MepOption[] = optionsOf(CASH_KIND);
  /** Tải lại khi có phiếu ghi sổ; bút toán ghi tay thì thấy ở lần mở trang sau. */
  protected readonly balances = relatedData<{ id: string }, readonly CashBalanceView[]>(
    signal({ id: 'balances' }),
    ['fin.receipt', 'fin.payment', 'fin.cash_account'],
    [],
    () => cashBalances(this.api),
  );
  private readonly rows = computed<readonly Row[]>(() => {
    const balances = new Map(this.balances.data().map((row) => [row.cashAccountId, row]));
    return this.store.items().map((account) => {
      const found = balances.get(account.id);
      return {
        ...account,
        kindText: CASH_KIND[account.kind],
        balance: found?.balance ?? null,
        note:
          found === undefined
            ? ''
            : found.balance === null
              ? 'Chung tài khoản sổ cái với quỹ bạn không xem được, nên không hiện số dư'
              : found.sharedWith.length > 0
                ? `Số dư chung với quỹ ${found.sharedWith.join(', ')}`
                : '',
      };
    });
  });
  protected readonly shown = { ...this.store, items: this.rows };
  protected readonly columns: readonly MepColumn<Row>[] = [
    { field: 'code', header: 'Mã', sortable: true },
    { field: 'name', header: 'Tên', sortable: true },
    { field: 'kindText', header: 'Loại' },
    { field: 'orgUnitId', header: 'Đơn vị', type: 'ref', refKind: 'ORG_UNIT' },
    { field: 'ledgerAccountCode', header: 'Tài khoản sổ cái' },
    { field: 'balance', header: 'Số dư', type: 'money' },
    { field: 'note', header: 'Ghi chú' },
    { field: 'status', header: 'Trạng thái', type: 'tag', tags: MASTER_STATUS },
  ];

  constructor() {
    this.store.load();
  }

  protected setKind(kind: CashAccountView['kind'] | null): void {
    this.store.setFilter(changeFilter(this.store.filter(), { kind: kind ?? undefined }));
  }
}
