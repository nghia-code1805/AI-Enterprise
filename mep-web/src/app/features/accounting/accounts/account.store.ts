import { inject, Injectable, signal } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  AccountCreateRequest,
  AccountReportTag,
  AccountUpdateRequest,
  AccountView,
  PageResultAccountView,
  SystemAccountView,
} from '@api/generated';
import { withIdempotencyKey } from '@core/http';
import { noTransition } from '@core/records';
import { allRows, relatedData, withRecord } from '@core/state';
import { signalStore } from '@ngrx/signals';

const TOPIC = 'acc.account';

export const REPORT_TAG: Readonly<Record<AccountReportTag, string>> = {
  LONG_TERM: 'Dài hạn',
  CASH_EQUIVALENT: 'Tương đương tiền',
  INTEREST: 'Chi phí lãi vay',
};

/** Danh mục theo Thông tư 99 và mọi tài khoản chi tiết của doanh nghiệp. Cấp ở trang. */
@Injectable()
export class AccountTree {
  private readonly api = inject(ApiClient);
  private readonly wanted = signal<{ id: string } | null>(null);

  readonly catalog = relatedData<{ id: string }, readonly SystemAccountView[]>(this.wanted, [], [], () =>
    this.api.get<OperationData, { 200: SystemAccountView[] }>({ url: '/api/system-accounts' }),
  );
  readonly details = allRows<AccountView>({
    topic: TOPIC,
    load: ({ page, size }) =>
      this.api.get<OperationData, { 200: PageResultAccountView }>({
        url: '/api/accounts',
        query: { sort: 'code,asc', page, size },
      }),
  });

  load(): void {
    if (this.wanted() === null) {
      this.wanted.set({ id: 'catalog' });
    } else {
      this.catalog.reload();
    }
    this.details.load();
  }
}

export const AccountStore = signalStore(
  withRecord<AccountView, AccountUpdateRequest, never, AccountCreateRequest>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      load: (id) => api.getWithETag<OperationData, { 200: AccountView }>({ url: '/api/accounts/{id}', path: { id } }),
      create: (body, key) =>
        api.postWithETag<OperationData, { 201: AccountView }>(
          { url: '/api/accounts', body },
          { context: withIdempotencyKey(key) },
        ),
      save: (id, body, ifMatch) =>
        api.putWithETag<OperationData, { 200: AccountView }>(
          { url: '/api/accounts/{id}', path: { id }, body },
          { ifMatch },
        ),
      transition: noTransition,
    };
  }),
);
