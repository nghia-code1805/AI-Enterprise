import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  PageResultSupplierView,
  SupplierCreateRequest,
  SupplierUpdateRequest,
  SupplierView,
} from '@api/generated';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withPagedList, withRecord } from '@core/state';
import { signalStore } from '@ngrx/signals';
import { PartnerAction } from '../partners/partner-page';
import { PARTNER_LIST_URL, PartnerFilter } from '../partners/partner-status';

const TOPIC = 'md.supplier';

/** Danh sách nhà cung cấp; bộ lọc, trang và thứ tự nằm trên địa chỉ trang. */
export const SupplierListStore = signalStore(
  withPagedList<SupplierView, PartnerFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      defaultSort: 'code,asc',
      url: PARTNER_LIST_URL,
      load: (query) =>
        api.get<OperationData, { 200: PageResultSupplierView }>({ url: '/api/suppliers', query: toListParams(query) }),
    };
  }),
);

/** Một nhà cung cấp đang mở. */
export const SupplierStore = signalStore(
  withRecord<SupplierView, SupplierUpdateRequest, PartnerAction, SupplierCreateRequest>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      load: (id) => api.getWithETag<OperationData, { 200: SupplierView }>({ url: '/api/suppliers/{id}', path: { id } }),
      create: (body, key) =>
        api.postWithETag<OperationData, { 201: SupplierView }>(
          { url: '/api/suppliers', body },
          { context: withIdempotencyKey(key) },
        ),
      save: (id, body, ifMatch) =>
        api.putWithETag<OperationData, { 200: SupplierView }>(
          { url: '/api/suppliers/{id}', path: { id }, body },
          { ifMatch },
        ),
      transition: (id, action, ifMatch, key) =>
        api.postWithETag<OperationData, { 200: SupplierView }>(
          { ...ACTIONS[action], path: { id } },
          { context: withIdempotencyKey(key), ...(ifMatch === null ? {} : { ifMatch }) },
        ),
    };
  }),
);

const ACTIONS = {
  approve: { url: '/api/suppliers/{id}/approve' },
  cancel: { url: '/api/suppliers/{id}/cancel' },
  deactivate: { url: '/api/suppliers/{id}/deactivate' },
  reactivate: { url: '/api/suppliers/{id}/reactivate' },
} as const satisfies Record<PartnerAction, { url: string }>;
