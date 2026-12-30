import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  PageResultPriceListSummaryView,
  PriceListCreateRequest,
  PriceListStatus,
  PriceListSummaryView,
  PriceListUpdateRequest,
  PriceListView,
} from '@api/generated';
import { isUuid } from '@core/documents';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withPagedList, withRecord } from '@core/state';
import { signalStore } from '@ngrx/signals';
import { PRICE_LIST_STATUS } from '../common/names';

const TOPIC = 'sal.price_list';

export interface PriceListFilter {
  q?: string;
  status?: PriceListStatus;
  customerId?: string;
}

const isPriceListStatus = (value: string | undefined): value is PriceListStatus =>
  value !== undefined && Object.hasOwn(PRICE_LIST_STATUS, value);

export const PriceListListStore = signalStore(
  withPagedList<PriceListSummaryView, PriceListFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      defaultSort: 'validFrom,desc',
      url: {
        filterKeys: ['q', 'status', 'customerId'],
        sorts: ['code', 'validFrom', 'createdAt'],
        readFilter: ({ q, status, customerId }) => ({
          ...(q === undefined ? {} : { q }),
          ...(isPriceListStatus(status) ? { status } : {}),
          ...(isUuid(customerId) ? { customerId } : {}),
        }),
      },
      load: (query) =>
        api.get<OperationData, { 200: PageResultPriceListSummaryView }>({
          url: '/api/price-lists',
          query: toListParams(query),
        }),
    };
  }),
);

const TRANSITIONS = {
  deactivate: { url: '/api/price-lists/{id}/deactivate' },
  reactivate: { url: '/api/price-lists/{id}/reactivate' },
} as const;

/** Một bảng giá đang mở. Không phải chứng từ: lưu là có hiệu lực ngay, không có bước duyệt. */
export const PriceListStore = signalStore(
  withRecord<PriceListView, PriceListUpdateRequest, keyof typeof TRANSITIONS, PriceListCreateRequest>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      load: (id) =>
        api.getWithETag<OperationData, { 200: PriceListView }>({ url: '/api/price-lists/{id}', path: { id } }),
      create: (body, key) =>
        api.postWithETag<OperationData, { 201: PriceListView }>(
          { url: '/api/price-lists', body },
          { context: withIdempotencyKey(key) },
        ),
      save: (id, body, ifMatch) =>
        api.putWithETag<OperationData, { 200: PriceListView }>(
          { url: '/api/price-lists/{id}', path: { id }, body },
          { ifMatch },
        ),
      transition: (id, action, ifMatch, key) =>
        api.postWithETag<OperationData, { 200: PriceListView }>(
          { ...TRANSITIONS[action], path: { id } },
          { context: withIdempotencyKey(key), ...(ifMatch === null ? {} : { ifMatch }) },
        ),
    };
  }),
);
