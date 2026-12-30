import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  DocumentHistoryEntry,
  DocumentStatus,
  PageResultRequisitionSummaryView,
  PageResultRfqSummaryView,
  RequisitionSummaryView,
  RequisitionView,
  RequisitionWriteRequest,
  RfqSummaryView,
} from '@api/generated';
import { isUuid } from '@core/documents';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withDocument, withPagedList } from '@core/state';
import { signalStore, withMethods } from '@ngrx/signals';
import { isIsoDate, recentRange } from '@shared/dates';
import { isDocumentStatus } from '@shared/document';
import { map, Observable } from 'rxjs';

const TOPIC = 'pur.requisition';

export interface RequisitionFilter {
  from: string;
  to: string;
  q?: string;
  status?: DocumentStatus;
  orgUnitId?: string;
  /** Đã duyệt mà chưa thành đơn mua. */
  awaitingOrder?: 'true';
}

export const RequisitionListStore = signalStore(
  withPagedList<RequisitionSummaryView, RequisitionFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      defaultSort: 'docDate,desc',
      url: {
        filterKeys: ['from', 'to', 'q', 'status', 'orgUnitId', 'awaitingOrder'],
        sorts: ['docDate', 'docNo', 'createdAt'],
        readFilter: ({ from, to, q, status, orgUnitId, awaitingOrder }) => {
          const range = recentRange();
          return {
            from: isIsoDate(from) ? from : range.from,
            to: isIsoDate(to) ? to : range.to,
            ...(q === undefined ? {} : { q }),
            ...(isDocumentStatus(status) ? { status } : {}),
            ...(isUuid(orgUnitId) ? { orgUnitId } : {}),
            ...(awaitingOrder === 'true' ? { awaitingOrder } : {}),
          };
        },
      },
      load: (query) =>
        api.get<OperationData, { 200: PageResultRequisitionSummaryView }>({
          url: '/api/requisitions',
          query: toListParams(query),
        }),
    };
  }),
);

const TRANSITIONS = {
  submit: { url: '/api/requisitions/{id}/submit' },
  approve: { url: '/api/requisitions/{id}/approve' },
  returnToDraft: { url: '/api/requisitions/{id}/return' },
} as const;

/** Một đề nghị mua đang mở. */
export const RequisitionStore = signalStore(
  withDocument<RequisitionView, RequisitionWriteRequest>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      load: (id) =>
        api.getWithETag<OperationData, { 200: RequisitionView }>({ url: '/api/requisitions/{id}', path: { id } }),
      create: (body, key) =>
        api.postWithETag<OperationData, { 201: RequisitionView }>(
          { url: '/api/requisitions', body },
          { context: withIdempotencyKey(key) },
        ),
      save: (id, body, ifMatch) =>
        api.putWithETag<OperationData, { 200: RequisitionView }>(
          { url: '/api/requisitions/{id}', path: { id }, body },
          { ifMatch },
        ),
      remove: (id, ifMatch) =>
        api
          .delete<OperationData, { 204: void }>({ url: '/api/requisitions/{id}', path: { id } }, { ifMatch })
          .pipe(map(() => true)),
      transition: (id, action, ifMatch, key, { comment, exceptionReason }) =>
        api.postWithETag<OperationData, { 200: RequisitionView }>(
          {
            ...TRANSITIONS[action],
            path: { id },
            body: action === 'approve' ? { comment, exceptionReason } : { comment },
          },
          { context: withIdempotencyKey(key), ...(action === 'submit' || ifMatch === null ? {} : { ifMatch }) },
        ),
    };
  }),
  withMethods((_store, api = inject(ApiClient)) => ({
    history: (id: string): Observable<DocumentHistoryEntry[]> =>
      api.get<OperationData, { 200: DocumentHistoryEntry[] }>({ url: '/api/requisitions/{id}/history', path: { id } }),
    /** Các lần hỏi giá đã lập từ đề nghị này. */
    rfqs: (requisitionId: string): Observable<RfqSummaryView[]> =>
      api
        .get<OperationData, { 200: PageResultRfqSummaryView }>({
          url: '/api/rfqs',
          query: { requisitionId, page: 0, size: 50 },
        })
        .pipe(map(({ items }) => items)),
  })),
);
