import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  DocumentHistoryEntry,
  DocumentStatus,
  JournalVoucherSummaryView,
  JournalVoucherView,
  JournalVoucherWriteRequest,
  PageResultJournalVoucherSummaryView,
} from '@api/generated';
import { isUuid } from '@core/documents';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withDocument, withPagedList } from '@core/state';
import { signalStore, withMethods } from '@ngrx/signals';
import { isIsoDate, recentRange } from '@shared/dates';
import { isDocumentStatus } from '@shared/document';
import { map, Observable } from 'rxjs';

const TOPIC = 'acc.journal_voucher';

export interface VoucherFilter {
  from: string;
  to: string;
  q?: string;
  status?: DocumentStatus;
  orgUnitId?: string;
  accountCode?: string;
}

export type VoucherRow = JournalVoucherSummaryView & { kindText: string };

/** Số hiệu tài khoản trên địa chỉ trang. */
export const isAccountCode = (text: string | undefined): text is string =>
  text !== undefined && /^[0-9][0-9A-Za-z._-]{0,19}$/.test(text);

export const VoucherListStore = signalStore(
  withPagedList<VoucherRow, VoucherFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      defaultSort: 'docDate,desc',
      url: {
        filterKeys: ['from', 'to', 'q', 'status', 'orgUnitId', 'accountCode'],
        sorts: ['docDate', 'docNo', 'createdAt'],
        readFilter: ({ from, to, q, status, orgUnitId, accountCode }) => {
          const range = recentRange();
          return {
            from: isIsoDate(from) ? from : range.from,
            to: isIsoDate(to) ? to : range.to,
            ...(q === undefined ? {} : { q }),
            ...(isDocumentStatus(status) ? { status } : {}),
            ...(isUuid(orgUnitId) ? { orgUnitId } : {}),
            ...(isAccountCode(accountCode) ? { accountCode } : {}),
          };
        },
      },
      load: (query) =>
        api
          .get<OperationData, { 200: PageResultJournalVoucherSummaryView }>({
            url: '/api/journal-vouchers',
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
  submit: { url: '/api/journal-vouchers/{id}/submit' },
  approve: { url: '/api/journal-vouchers/{id}/approve' },
  returnToDraft: { url: '/api/journal-vouchers/{id}/return' },
  reverse: { url: '/api/journal-vouchers/{id}/reverse' },
} as const;

/** Một phiếu kế toán đang mở. Thao tác `reverse` trả về phiếu đảo vừa lập; lý do đảo nằm ở diễn giải của phiếu đảo. */
export const VoucherStore = signalStore(
  withDocument<JournalVoucherView, JournalVoucherWriteRequest, JournalVoucherWriteRequest, 'reverse'>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      load: (id) =>
        api.getWithETag<OperationData, { 200: JournalVoucherView }>({
          url: '/api/journal-vouchers/{id}',
          path: { id },
        }),
      create: (body, key) =>
        api.postWithETag<OperationData, { 201: JournalVoucherView }>(
          { url: '/api/journal-vouchers', body },
          { context: withIdempotencyKey(key) },
        ),
      save: (id, body, ifMatch) =>
        api.putWithETag<OperationData, { 200: JournalVoucherView }>(
          { url: '/api/journal-vouchers/{id}', path: { id }, body },
          { ifMatch },
        ),
      remove: (id, ifMatch) =>
        api
          .delete<OperationData, { 204: void }>({ url: '/api/journal-vouchers/{id}', path: { id } }, { ifMatch })
          .pipe(map(() => true)),
      transition: (id, action, ifMatch, key, { comment, exceptionReason }) =>
        api.postWithETag<OperationData, { 200: JournalVoucherView }>(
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
        url: '/api/journal-vouchers/{id}/history',
        path: { id },
      }),
  })),
);
