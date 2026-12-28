import { inject, Injectable } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  CustomerBankAccountCreateRequest,
  CustomerBankAccountUpdateRequest,
  CustomerBankAccountView,
  PageResultCustomerBankAccountView,
} from '@api/generated';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withPagedList, withRecord } from '@core/state';
import { signalStore } from '@ngrx/signals';
import { throwError } from 'rxjs';

const TOPIC = 'md.customer_bank_account';

/** Khách hàng mà các tài khoản đang xem thuộc về: nằm trong mọi địa chỉ API của tài khoản. */
@Injectable()
export class BankAccountOwner {
  customerId = '';
}

export const BankAccountListStore = signalStore(
  withPagedList<CustomerBankAccountView, object>(() => {
    const api = inject(ApiClient);
    const owner = inject(BankAccountOwner);
    return {
      topic: TOPIC,
      defaultSort: 'createdAt,asc',
      load: (query) =>
        api.get<OperationData, { 200: PageResultCustomerBankAccountView }>({
          url: '/api/customers/{customerId}/bank-accounts',
          path: { customerId: owner.customerId },
          query: toListParams(query),
        }),
    };
  }),
);

/** Tài khoản đang sửa hoặc đang thêm. Tài khoản không có bước duyệt nên không có chuyển trạng thái. */
export const BankAccountStore = signalStore(
  withRecord<CustomerBankAccountView, CustomerBankAccountUpdateRequest, never, CustomerBankAccountCreateRequest>(() => {
    const api = inject(ApiClient);
    const owner = inject(BankAccountOwner);
    const pathOf = (id: string) => ({ customerId: owner.customerId, id });
    return {
      topic: TOPIC,
      load: (id) =>
        api.getWithETag<OperationData, { 200: CustomerBankAccountView }>({
          url: '/api/customers/{customerId}/bank-accounts/{id}',
          path: pathOf(id),
        }),
      create: (body, key) =>
        api.postWithETag<OperationData, { 201: CustomerBankAccountView }>(
          { url: '/api/customers/{customerId}/bank-accounts', path: { customerId: owner.customerId }, body },
          { context: withIdempotencyKey(key) },
        ),
      save: (id, body, ifMatch) =>
        api.putWithETag<OperationData, { 200: CustomerBankAccountView }>(
          { url: '/api/customers/{customerId}/bank-accounts/{id}', path: pathOf(id), body },
          { ifMatch },
        ),
      transition: () => throwError(() => new Error('Tài khoản ngân hàng không có bước chuyển trạng thái.')),
    };
  }),
);
