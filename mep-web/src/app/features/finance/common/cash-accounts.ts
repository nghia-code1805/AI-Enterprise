import { computed, inject, Injectable } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type { CashAccountView, CashBalanceView, CashKind, PageResultCashAccountView } from '@api/generated';
import { SessionStore } from '@core/session';
import { allRows } from '@core/state';
import type { MepOption } from '@ui';
import type { Observable } from 'rxjs';

export const CASH_ACCOUNT_TOPIC = 'fin.cash_account';

/** Mọi quỹ người dùng xem được. Một doanh nghiệp chỉ có vài quỹ nên tải hết một lần: để chọn, và để hiện tên theo id. */
@Injectable()
export class CashAccounts {
  private readonly api = inject(ApiClient);
  private readonly all = allRows<CashAccountView>({
    topic: CASH_ACCOUNT_TOPIC,
    load: (page) =>
      this.api.get<OperationData, { 200: PageResultCashAccountView }>({
        url: '/api/cash-accounts',
        query: { ...page, sort: 'code,asc' },
      }),
  });

  readonly items = this.all.items;
  readonly loading = this.all.loading;
  readonly error = this.all.error;

  constructor() {
    if (inject(SessionStore).can('finance.cash-account:read')) {
      this.all.load();
    }
  }

  reload(): void {
    this.all.load();
  }

  find(id: string | null | undefined): CashAccountView | null {
    return this.items().find((account) => account.id === id) ?? null;
  }

  /** `QTM · Quỹ tiền mặt`; chưa tải xong hoặc không xem được thì là gạch ngang. */
  nameOf(id: string): string {
    const account = this.find(id);
    return account === null ? '—' : nameOf(account);
  }

  /** Mọi quỹ, kể cả đã ngừng dùng: để lọc danh sách phiếu. */
  readonly everyOption = computed(() => this.items().map(optionOf));
  /** Như trên, chỉ tài khoản ngân hàng: để lọc sao kê, lệnh chuyển tiền. */
  readonly everyBank = computed(() =>
    this.items()
      .filter(({ kind }) => kind === 'BANK')
      .map(optionOf),
  );

  /** Các quỹ đang dùng để chọn. `kept` là quỹ của phiếu đang sửa: đã ngừng dùng vẫn hiện, để người sửa thấy mà đổi. */
  options(kind: CashKind | null, kept: string | null = null): MepOption[] {
    return this.items()
      .filter(
        (account) => account.id === kept || (account.status === 'ACTIVE' && (kind === null || account.kind === kind)),
      )
      .map(optionOf);
  }
}

const optionOf = (account: CashAccountView): MepOption => ({ value: account.id, label: nameOf(account) });

export const nameOf = ({ code, name }: { code: string; name: string }): string => `${code} · ${name}`;

/** Số dư theo sổ cái của mọi quỹ xem được, tới hết hôm nay. */
export const cashBalances = (api: ApiClient): Observable<CashBalanceView[]> =>
  api.get<OperationData, { 200: CashBalanceView[] }>({ url: '/api/cash-accounts/balances' });
