import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  AssetDisposalInvoiceRequest,
  AssetDisposalKind,
  AssetDisposalRequest,
  AssetDisposalSummaryView,
  AssetDisposalView,
  DocumentHistoryEntry,
  DocumentStatus,
  PageResultAssetDisposalSummaryView,
} from '@api/generated';
import { isUuid } from '@core/documents';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withDocument, withPagedList } from '@core/state';
import { signalStore, withMethods } from '@ngrx/signals';
import { isIsoDate, recentRange } from '@shared/dates';
import { isDocumentStatus } from '@shared/document';
import { isKeyOf } from '@shared/records';
import { map, Observable } from 'rxjs';
import { reversalText } from '../cards/card.store';

const TOPIC = 'acc.asset_disposal';

export const DISPOSAL_KIND: Readonly<Record<AssetDisposalKind, string>> = {
  SCRAP: 'Thanh lý',
  SALE: 'Nhượng bán',
  LOSS: 'Mất, hỏng',
};
const isDisposalKind = isKeyOf(DISPOSAL_KIND);

export interface DisposalFilter {
  from: string;
  to: string;
  q?: string;
  status?: DocumentStatus;
  orgUnitId?: string;
  kind?: AssetDisposalKind;
  /** Chỉ các lần nhượng bán chưa gắn hóa đơn bán. */
  missingInvoice?: 'true';
}

export type DisposalRow = AssetDisposalSummaryView & { kindName: string; kindText: string };

export const DisposalListStore = signalStore(
  withPagedList<DisposalRow, DisposalFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      defaultSort: 'docDate,desc',
      url: {
        filterKeys: ['from', 'to', 'q', 'status', 'orgUnitId', 'kind', 'missingInvoice'],
        sorts: ['docDate', 'docNo', 'createdAt'],
        readFilter: ({ from, to, q, status, orgUnitId, kind, missingInvoice }) => {
          const range = recentRange();
          return {
            from: isIsoDate(from) ? from : range.from,
            to: isIsoDate(to) ? to : range.to,
            ...(q === undefined ? {} : { q }),
            ...(isDocumentStatus(status) ? { status } : {}),
            ...(isUuid(orgUnitId) ? { orgUnitId } : {}),
            ...(kind !== undefined && isDisposalKind(kind) ? { kind } : {}),
            ...(missingInvoice === 'true' ? { missingInvoice } : {}),
          };
        },
      },
      load: (query) =>
        api
          .get<OperationData, { 200: PageResultAssetDisposalSummaryView }>({
            url: '/api/asset-disposals',
            query: toListParams(query),
          })
          .pipe(
            map((page) => ({
              ...page,
              items: page.items.map((row) => ({
                ...row,
                kindName: DISPOSAL_KIND[row.kind],
                kindText: reversalText(row),
              })),
            })),
          ),
    };
  }),
);

const TRANSITIONS = {
  submit: { url: '/api/asset-disposals/{id}/submit' },
  approve: { url: '/api/asset-disposals/{id}/approve' },
  returnToDraft: { url: '/api/asset-disposals/{id}/return' },
  reverse: { url: '/api/asset-disposals/{id}/reverse' },
  recalculate: { url: '/api/asset-disposals/{id}/recalculate' },
} as const;

/** Một chứng từ ghi giảm đang mở. `reverse` trả về phiếu đảo; `recalculate` tính lại số theo thẻ hiện tại của bản nháp. */
export const DisposalStore = signalStore(
  withDocument<AssetDisposalView, AssetDisposalRequest, AssetDisposalRequest, 'reverse' | 'recalculate'>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      load: (id) =>
        api.getWithETag<OperationData, { 200: AssetDisposalView }>({ url: '/api/asset-disposals/{id}', path: { id } }),
      create: (body, key) =>
        api.postWithETag<OperationData, { 201: AssetDisposalView }>(
          { url: '/api/asset-disposals', body },
          { context: withIdempotencyKey(key) },
        ),
      save: (id, body, ifMatch) =>
        api.putWithETag<OperationData, { 200: AssetDisposalView }>(
          { url: '/api/asset-disposals/{id}', path: { id }, body },
          { ifMatch },
        ),
      remove: (id, ifMatch) =>
        api
          .delete<OperationData, { 204: void }>({ url: '/api/asset-disposals/{id}', path: { id } }, { ifMatch })
          .pipe(map(() => true)),
      transition: (id, action, ifMatch, key, { comment, exceptionReason }) =>
        api.postWithETag<OperationData, { 200: AssetDisposalView }>(
          {
            ...TRANSITIONS[action],
            path: { id },
            ...(action === 'recalculate'
              ? {}
              : {
                  body:
                    action === 'approve'
                      ? { comment, exceptionReason }
                      : action === 'reverse'
                        ? { docDate: null, reason: comment }
                        : { comment },
                }),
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
      api.get<OperationData, { 200: DocumentHistoryEntry[] }>({
        url: '/api/asset-disposals/{id}/history',
        path: { id },
      }),
    attachInvoice: (id: string, body: AssetDisposalInvoiceRequest, key: string): Observable<unknown> =>
      api.post<OperationData, { 200: AssetDisposalView }>(
        { url: '/api/asset-disposals/{id}/invoices', path: { id }, body },
        { context: withIdempotencyKey(key) },
      ),
    detachInvoice: (id: string, linkId: string, reason: string, key: string): Observable<unknown> =>
      api.post<OperationData, { 200: AssetDisposalView }>(
        { url: '/api/asset-disposals/{id}/invoices/{linkId}/remove', path: { id, linkId }, body: { reason } },
        { context: withIdempotencyKey(key) },
      ),
  })),
);
