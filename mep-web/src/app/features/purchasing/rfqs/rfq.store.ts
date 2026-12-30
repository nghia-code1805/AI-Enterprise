import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  PageResultRfqSummaryView,
  RfqCloseRequest,
  RfqCreateRequest,
  RfqQuoteRequest,
  RfqStatus,
  RfqSummaryView,
  RfqUpdateRequest,
  RfqView,
} from '@api/generated';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withPagedList, withRecord } from '@core/state';
import { signalStore } from '@ngrx/signals';
import { RFQ_STATUS } from '../common/names';

const TOPIC = 'pur.rfq';

export interface RfqFilter {
  q?: string;
  status?: RfqStatus;
}

const isRfqStatus = (value: string | undefined): value is RfqStatus =>
  value !== undefined && Object.hasOwn(RFQ_STATUS, value);

export const RfqListStore = signalStore(
  withPagedList<RfqSummaryView, RfqFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      defaultSort: 'createdAt,desc',
      url: {
        filterKeys: ['q', 'status'],
        sorts: ['code', 'createdAt', 'responseDue'],
        readFilter: ({ q, status }) => ({
          ...(q === undefined ? {} : { q }),
          ...(isRfqStatus(status) ? { status } : {}),
        }),
      },
      load: (query) =>
        api.get<OperationData, { 200: PageResultRfqSummaryView }>({ url: '/api/rfqs', query: toListParams(query) }),
    };
  }),
);

/** Hai việc sửa: thông tin chung cùng danh sách nơi hỏi giá, hoặc báo giá của một nơi. */
export type RfqChange = { header: RfqUpdateRequest } | { supplierId: string; quote: RfqQuoteRequest };

/**
 * Một yêu cầu báo giá đang mở. `close` nhận nơi được chọn, kho và ngày của đơn mua sẽ lập ở `data` (`RfqCloseRequest`); `cancel` nhận lý do ở
 * `comment`.
 */
export const RfqStore = signalStore(
  withRecord<RfqView, RfqChange, 'close' | 'cancel', RfqCreateRequest>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      load: (id) => api.getWithETag<OperationData, { 200: RfqView }>({ url: '/api/rfqs/{id}', path: { id } }),
      create: (body, key) =>
        api.postWithETag<OperationData, { 201: RfqView }>(
          { url: '/api/rfqs', body },
          { context: withIdempotencyKey(key) },
        ),
      save: (id, change, ifMatch) =>
        api.putWithETag<OperationData, { 200: RfqView }>(
          'header' in change
            ? { url: '/api/rfqs/{id}', path: { id }, body: change.header }
            : {
                url: '/api/rfqs/{id}/quotes/{supplierId}',
                path: { id, supplierId: change.supplierId },
                body: change.quote,
              },
          { ifMatch },
        ),
      transition: (id, action, ifMatch, key, { comment, data }) =>
        api.postWithETag<OperationData, { 200: RfqView }>(
          action === 'close'
            ? { url: '/api/rfqs/{id}/close', path: { id }, body: data as RfqCloseRequest }
            : { url: '/api/rfqs/{id}/cancel', path: { id }, body: { reason: comment } },
          { context: withIdempotencyKey(key), ...(ifMatch === null ? {} : { ifMatch }) },
        ),
    };
  }),
);
