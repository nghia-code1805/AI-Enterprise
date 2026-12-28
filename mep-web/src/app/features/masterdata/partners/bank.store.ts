import { inject, Injectable } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  CustomerBankAccountView,
  PartnerKind,
  SupplierBankAccountCreateRequest,
  SupplierBankAccountUpdateRequest,
  SupplierBankAccountView,
} from '@api/generated';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withPagedList, withRecord } from '@core/state';
import { signalStore } from '@ngrx/signals';
import { noTransition } from '../common/master-stores';
import { PARTNER } from './partner';

/** Tài khoản của khách hàng và của nhà cung cấp chỉ khác nhau ở id của chủ, mà màn hình không đọc tới. */
export type BankAccountView = Omit<CustomerBankAccountView, 'customerId'> | Omit<SupplierBankAccountView, 'supplierId'>;

interface BankAccountPage {
  items: BankAccountView[];
  page: number;
  size: number;
  totalItems: number;
  totalPages: number;
}

const API = {
  CUSTOMER: {
    topic: 'md.customer_bank_account',
    list: { url: '/api/customers/{partnerId}/bank-accounts' },
    one: { url: '/api/customers/{partnerId}/bank-accounts/{id}' },
  },
  SUPPLIER: {
    topic: 'md.supplier_bank_account',
    list: { url: '/api/suppliers/{partnerId}/bank-accounts' },
    one: { url: '/api/suppliers/{partnerId}/bank-accounts/{id}' },
  },
} as const satisfies Record<PartnerKind, unknown>;

/** Đối tác mà các tài khoản đang xem thuộc về: nằm trong mọi địa chỉ API của tài khoản. */
@Injectable()
export class BankAccountOwner {
  partnerId = '';
}

export const BankAccountListStore = signalStore(
  withPagedList<BankAccountView, object>(() => {
    const api = inject(ApiClient);
    const owner = inject(BankAccountOwner);
    const { topic, list } = API[inject(PARTNER).kind];
    return {
      topic,
      defaultSort: 'createdAt,asc',
      load: (query) =>
        api.get<OperationData, { 200: BankAccountPage }>({
          ...list,
          path: { partnerId: owner.partnerId },
          query: toListParams(query),
        }),
    };
  }),
);

/** Tài khoản đang sửa hoặc đang thêm. */
export const BankAccountStore = signalStore(
  withRecord<BankAccountView, SupplierBankAccountUpdateRequest, never, SupplierBankAccountCreateRequest>(() => {
    const api = inject(ApiClient);
    const owner = inject(BankAccountOwner);
    const { topic, list, one } = API[inject(PARTNER).kind];
    const pathOf = (id: string) => ({ partnerId: owner.partnerId, id });
    return {
      topic,
      load: (id) => api.getWithETag<OperationData, { 200: BankAccountView }>({ ...one, path: pathOf(id) }),
      create: (body, key) =>
        api.postWithETag<OperationData, { 201: BankAccountView }>(
          { ...list, path: { partnerId: owner.partnerId }, body },
          { context: withIdempotencyKey(key) },
        ),
      save: (id, body, ifMatch) =>
        api.putWithETag<OperationData, { 200: BankAccountView }>({ ...one, path: pathOf(id), body }, { ifMatch }),
      transition: noTransition,
    };
  }),
);
