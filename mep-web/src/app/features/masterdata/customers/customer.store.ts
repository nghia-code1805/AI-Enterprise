import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  CustomerCreateRequest,
  CustomerCreditLimitRequest,
  CustomerUpdateRequest,
  CustomerView,
  PageResultCustomerView,
  PartnerStatus,
} from '@api/generated';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withPagedList, withRecord } from '@core/state';
import { signalStore } from '@ngrx/signals';
import { isCustomerStatus } from './customer-status';

const TOPIC = 'md.customer';

export interface CustomerFilter {
  q?: string;
  status?: PartnerStatus;
}

/** Danh sách khách hàng; bộ lọc, trang và thứ tự nằm trên địa chỉ trang. */
export const CustomerListStore = signalStore(
  withPagedList<CustomerView, CustomerFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      defaultSort: 'code,asc',
      url: {
        filterKeys: ['q', 'status'],
        sorts: ['code', 'name', 'createdAt'],
        readFilter: ({ q, status }) => ({
          ...(q === undefined ? {} : { q }),
          ...(isCustomerStatus(status) ? { status } : {}),
        }),
      },
      load: (query) =>
        api.get<OperationData, { 200: PageResultCustomerView }>({ url: '/api/customers', query: toListParams(query) }),
    };
  }),
);

export type CustomerAction = 'approve' | 'cancel' | 'deactivate' | 'reactivate';

/** Sửa thông tin chung, hoặc đặt hạn mức công nợ: hai đường của lõi, cùng một bản ghi và cùng một `ETag`. */
export type CustomerChange =
  { kind: 'details'; body: CustomerUpdateRequest } | { kind: 'creditLimit'; body: CustomerCreditLimitRequest };

/** Một khách hàng đang mở. */
export const CustomerStore = signalStore(
  withRecord<CustomerView, CustomerChange, CustomerAction, CustomerCreateRequest>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      load: (id) => api.getWithETag<OperationData, { 200: CustomerView }>({ url: '/api/customers/{id}', path: { id } }),
      create: (body, key) =>
        api.postWithETag<OperationData, { 201: CustomerView }>(
          { url: '/api/customers', body },
          { context: withIdempotencyKey(key) },
        ),
      save: (id, change, ifMatch) =>
        change.kind === 'details'
          ? api.putWithETag<OperationData, { 200: CustomerView }>(
              { url: '/api/customers/{id}', path: { id }, body: change.body },
              { ifMatch },
            )
          : api.putWithETag<OperationData, { 200: CustomerView }>(
              { url: '/api/customers/{id}/credit-limit', path: { id }, body: change.body },
              { ifMatch },
            ),
      transition: (id, action, ifMatch, key) =>
        api.postWithETag<OperationData, { 200: CustomerView }>(
          { ...ACTIONS[action], path: { id } },
          { context: withIdempotencyKey(key), ...(ifMatch === null ? {} : { ifMatch }) },
        ),
    };
  }),
);

const ACTIONS = {
  approve: { url: '/api/customers/{id}/approve' },
  cancel: { url: '/api/customers/{id}/cancel' },
  deactivate: { url: '/api/customers/{id}/deactivate' },
  reactivate: { url: '/api/customers/{id}/reactivate' },
} as const satisfies Record<CustomerAction, { url: string }>;
