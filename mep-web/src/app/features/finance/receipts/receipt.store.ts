import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  DocumentHistoryEntry,
  DocumentStatus,
  PageResultReceiptSummaryView,
  ReceiptKind,
  ReceiptSummaryView,
  ReceiptView,
  ReceiptWriteRequest,
  SalaryReturn,
} from '@api/generated';
import { isUuid } from '@core/documents';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withDocument, withPagedList } from '@core/state';
import { signalStore, withMethods } from '@ngrx/signals';
import { isIsoDate, recentRange } from '@shared/dates';
import { isDocumentStatus } from '@shared/document';
import { map, Observable } from 'rxjs';
import { isReceiptKind, kindText, RECEIPT_KIND } from '../common/names';

export const RECEIPT_TOPIC = 'fin.receipt';

export interface ReceiptFilter {
  from: string;
  to: string;
  q?: string;
  status?: DocumentStatus;
  kind?: ReceiptKind;
  cashAccountId?: string;
  customerId?: string;
}

export type ReceiptRow = ReceiptSummaryView & { kindText: string };

export const ReceiptListStore = signalStore(
  withPagedList<ReceiptRow, ReceiptFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: RECEIPT_TOPIC,
      defaultSort: 'docDate,desc',
      url: {
        filterKeys: ['from', 'to', 'q', 'status', 'kind', 'cashAccountId', 'customerId'],
        sorts: ['docDate', 'docNo', 'createdAt'],
        readFilter: ({ from, to, q, status, kind, cashAccountId, customerId }) => {
          const range = recentRange();
          return {
            from: isIsoDate(from) ? from : range.from,
            to: isIsoDate(to) ? to : range.to,
            ...(q === undefined ? {} : { q }),
            ...(isDocumentStatus(status) ? { status } : {}),
            ...(isReceiptKind(kind) ? { kind } : {}),
            ...(isUuid(cashAccountId) ? { cashAccountId } : {}),
            ...(isUuid(customerId) ? { customerId } : {}),
          };
        },
      },
      load: (query) =>
        api
          .get<OperationData, { 200: PageResultReceiptSummaryView }>({
            url: '/api/receipts',
            query: toListParams(query),
          })
          .pipe(
            map((page) => ({
              ...page,
              items: page.items.map((row) => ({
                ...row,
                kindText: kindText(RECEIPT_KIND[row.kind], row.reversalOfId),
              })),
            })),
          ),
    };
  }),
);

const TRANSITIONS = {
  submit: { url: '/api/receipts/{id}/submit' },
  approve: { url: '/api/receipts/{id}/approve' },
  returnToDraft: { url: '/api/receipts/{id}/return' },
  reverse: { url: '/api/receipts/{id}/reverse' },
} as const;

/** Một phiếu thu đang mở. Thao tác `reverse` trả về phiếu đảo vừa lập. */
export const ReceiptStore = signalStore(
  withDocument<ReceiptView, ReceiptWriteRequest, ReceiptWriteRequest, 'reverse'>(() => {
    const api = inject(ApiClient);
    return {
      topic: RECEIPT_TOPIC,
      load: (id) => api.getWithETag<OperationData, { 200: ReceiptView }>({ url: '/api/receipts/{id}', path: { id } }),
      create: (body, key) =>
        api.postWithETag<OperationData, { 201: ReceiptView }>(
          { url: '/api/receipts', body },
          { context: withIdempotencyKey(key) },
        ),
      save: (id, body, ifMatch) =>
        api.putWithETag<OperationData, { 200: ReceiptView }>(
          { url: '/api/receipts/{id}', path: { id }, body },
          { ifMatch },
        ),
      remove: (id, ifMatch) =>
        api
          .delete<OperationData, { 204: void }>({ url: '/api/receipts/{id}', path: { id } }, { ifMatch })
          .pipe(map(() => true)),
      transition: (id, action, ifMatch, key, { comment, exceptionReason }) =>
        api.postWithETag<OperationData, { 200: ReceiptView }>(
          {
            ...TRANSITIONS[action],
            path: { id },
            body:
              action === 'approve'
                ? { comment, exceptionReason }
                : action === 'reverse'
                  ? { docDate: null, reason: comment }
                  : { comment },
          },
          {
            context: withIdempotencyKey(key),
            ...(action === 'submit' || action === 'reverse' || ifMatch === null ? {} : { ifMatch }),
          },
        ),
    };
  }),
  withMethods((_store, api = inject(ApiClient)) => ({
    history: (id: string): Observable<DocumentHistoryEntry[]> =>
      api.get<OperationData, { 200: DocumentHistoryEntry[] }>({ url: '/api/receipts/{id}/history', path: { id } }),
  })),
);

/** Lương ngân hàng đã trả lại mà chưa có phiếu thu; không có tên người. */
export const openSalaryReturns = (api: ApiClient): Observable<SalaryReturn[]> =>
  api.get<OperationData, { 200: SalaryReturn[] }>({ url: '/api/receipts/salary-returns' });
