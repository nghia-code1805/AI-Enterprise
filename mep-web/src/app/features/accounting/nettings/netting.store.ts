import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  DocumentHistoryEntry,
  DocumentStatus,
  NettingVoucherSummaryView,
  NettingVoucherView,
  NettingVoucherWriteRequest,
  PageResultNettingVoucherSummaryView,
} from '@api/generated';
import { isUuid } from '@core/documents';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withDocument, withPagedList } from '@core/state';
import { signalStore, withMethods } from '@ngrx/signals';
import { isIsoDate, recentRange } from '@shared/dates';
import { isDocumentStatus } from '@shared/document';
import { map, Observable } from 'rxjs';

const TOPIC = 'acc.netting_voucher';

export interface NettingFilter {
  from: string;
  to: string;
  q?: string;
  status?: DocumentStatus;
  orgUnitId?: string;
  customerId?: string;
  supplierId?: string;
}

export type NettingRow = NettingVoucherSummaryView & { kindText: string };

export const NettingListStore = signalStore(
  withPagedList<NettingRow, NettingFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      defaultSort: 'docDate,desc',
      url: {
        filterKeys: ['from', 'to', 'q', 'status', 'orgUnitId', 'customerId', 'supplierId'],
        sorts: ['docDate', 'docNo', 'createdAt'],
        readFilter: ({ from, to, q, status, orgUnitId, customerId, supplierId }) => {
          const range = recentRange();
          return {
            from: isIsoDate(from) ? from : range.from,
            to: isIsoDate(to) ? to : range.to,
            ...(q === undefined ? {} : { q }),
            ...(isDocumentStatus(status) ? { status } : {}),
            ...(isUuid(orgUnitId) ? { orgUnitId } : {}),
            ...(isUuid(customerId) ? { customerId } : {}),
            ...(isUuid(supplierId) ? { supplierId } : {}),
          };
        },
      },
      load: (query) =>
        api
          .get<OperationData, { 200: PageResultNettingVoucherSummaryView }>({
            url: '/api/netting-vouchers',
            query: toListParams(query),
          })
          .pipe(
            map((page) => ({
              ...page,
              items: page.items.map((row) => ({
                ...row,
                kindText: row.reversalOfId !== null ? 'Phiếu đảo' : row.reversedById !== null ? 'Đã có phiếu đảo' : '',
              })),
            })),
          ),
    };
  }),
);

const TRANSITIONS = {
  submit: { url: '/api/netting-vouchers/{id}/submit' },
  approve: { url: '/api/netting-vouchers/{id}/approve' },
  returnToDraft: { url: '/api/netting-vouchers/{id}/return' },
  reverse: { url: '/api/netting-vouchers/{id}/reverse' },
} as const;

/** Một chứng từ bù trừ đang mở. Thao tác `reverse` trả về phiếu đảo vừa lập; lý do đảo nằm ở diễn giải của phiếu đảo. */
export const NettingStore = signalStore(
  withDocument<NettingVoucherView, NettingVoucherWriteRequest, NettingVoucherWriteRequest, 'reverse'>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      load: (id) =>
        api.getWithETag<OperationData, { 200: NettingVoucherView }>({
          url: '/api/netting-vouchers/{id}',
          path: { id },
        }),
      create: (body, key) =>
        api.postWithETag<OperationData, { 201: NettingVoucherView }>(
          { url: '/api/netting-vouchers', body },
          { context: withIdempotencyKey(key) },
        ),
      save: (id, body, ifMatch) =>
        api.putWithETag<OperationData, { 200: NettingVoucherView }>(
          { url: '/api/netting-vouchers/{id}', path: { id }, body },
          { ifMatch },
        ),
      remove: (id, ifMatch) =>
        api
          .delete<OperationData, { 204: void }>({ url: '/api/netting-vouchers/{id}', path: { id } }, { ifMatch })
          .pipe(map(() => true)),
      transition: (id, action, ifMatch, key, { comment, exceptionReason }) =>
        api.postWithETag<OperationData, { 200: NettingVoucherView }>(
          {
            ...TRANSITIONS[action],
            path: { id },
            body:
              action === 'approve'
                ? { comment, exceptionReason }
                : action === 'reverse'
                  ? { docDate: null, description: comment }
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
      api.get<OperationData, { 200: DocumentHistoryEntry[] }>({
        url: '/api/netting-vouchers/{id}/history',
        path: { id },
      }),
  })),
);
