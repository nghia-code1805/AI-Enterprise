import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  DocumentHistoryEntry,
  DocumentStatus,
  PageResultStockCountSummaryView,
  StockCountCreateRequest,
  StockCountSummaryView,
  StockCountUpdateRequest,
  StockCountView,
} from '@api/generated';
import { isUuid } from '@core/documents';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withDocument, withPagedList } from '@core/state';
import { signalStore, withMethods } from '@ngrx/signals';
import { isIsoDate, recentRange } from '@shared/dates';
import { isDocumentStatus } from '@shared/document';
import { map, Observable } from 'rxjs';

const TOPIC = 'inv.stock_count';

export interface CountFilter {
  from: string;
  to: string;
  q?: string;
  status?: DocumentStatus;
  warehouseId?: string;
}

export const CountListStore = signalStore(
  withPagedList<StockCountSummaryView, CountFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      defaultSort: 'docDate,desc',
      url: {
        filterKeys: ['from', 'to', 'q', 'status', 'warehouseId'],
        sorts: ['docDate', 'docNo', 'createdAt'],
        readFilter: ({ from, to, q, status, warehouseId }) => {
          const range = recentRange();
          return {
            from: isIsoDate(from) ? from : range.from,
            to: isIsoDate(to) ? to : range.to,
            ...(q === undefined ? {} : { q }),
            ...(isDocumentStatus(status) ? { status } : {}),
            ...(isUuid(warehouseId) ? { warehouseId } : {}),
          };
        },
      },
      load: (query) =>
        api.get<OperationData, { 200: PageResultStockCountSummaryView }>({
          url: '/api/stock-counts',
          query: toListParams(query),
        }),
    };
  }),
);

const TRANSITIONS = {
  submit: { url: '/api/stock-counts/{id}/submit' },
  approve: { url: '/api/stock-counts/{id}/approve' },
  returnToDraft: { url: '/api/stock-counts/{id}/return' },
  recalculate: { url: '/api/stock-counts/{id}/recalculate' },
} as const;

/** Một biên bản kiểm kê. `recalculate` chép lại số hệ thống theo tồn hiện tại, giữ nguyên số đếm. */
export const CountStore = signalStore(
  withDocument<StockCountView, StockCountUpdateRequest, StockCountCreateRequest, 'recalculate'>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      load: (id) =>
        api.getWithETag<OperationData, { 200: StockCountView }>({ url: '/api/stock-counts/{id}', path: { id } }),
      create: (body, key) =>
        api.postWithETag<OperationData, { 201: StockCountView }>(
          { url: '/api/stock-counts', body },
          { context: withIdempotencyKey(key) },
        ),
      save: (id, body, ifMatch) =>
        api.putWithETag<OperationData, { 200: StockCountView }>(
          { url: '/api/stock-counts/{id}', path: { id }, body },
          { ifMatch },
        ),
      remove: (id, ifMatch) =>
        api
          .delete<OperationData, { 204: void }>({ url: '/api/stock-counts/{id}', path: { id } }, { ifMatch })
          .pipe(map(() => true)),
      transition: (id, action, ifMatch, key, { comment, exceptionReason }) =>
        api.postWithETag<OperationData, { 200: StockCountView }>(
          {
            ...TRANSITIONS[action],
            path: { id },
            ...(action === 'recalculate'
              ? {}
              : { body: action === 'approve' ? { comment, exceptionReason } : { comment } }),
          },
          { context: withIdempotencyKey(key), ...(action === 'submit' || ifMatch === null ? {} : { ifMatch }) },
        ),
    };
  }),
  withMethods((_store, api = inject(ApiClient)) => ({
    history: (id: string): Observable<DocumentHistoryEntry[]> =>
      api.get<OperationData, { 200: DocumentHistoryEntry[] }>({ url: '/api/stock-counts/{id}/history', path: { id } }),
  })),
);
