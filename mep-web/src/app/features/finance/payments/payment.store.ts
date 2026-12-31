import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  DocumentHistoryEntry,
  DocumentStatus,
  PageResultPaymentSummaryView,
  ContributionAmounts,
  PaymentKind,
  PaymentSummaryView,
  PaymentView,
  PaymentWriteRequest,
  SalaryPayable,
  TaxDuesView,
} from '@api/generated';
import { isUuid } from '@core/documents';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withDocument, withPagedList } from '@core/state';
import { signalStore, withMethods } from '@ngrx/signals';
import { isIsoDate, recentRange } from '@shared/dates';
import { isDocumentStatus } from '@shared/document';
import { map, Observable } from 'rxjs';
import { isPaymentKind, kindText, PAYMENT_KIND } from '../common/names';

export const PAYMENT_TOPIC = 'fin.payment';

export interface PaymentFilter {
  from: string;
  to: string;
  q?: string;
  status?: DocumentStatus;
  kind?: PaymentKind;
  cashAccountId?: string;
  supplierId?: string;
}

export type PaymentRow = PaymentSummaryView & { kindText: string };

export const PaymentListStore = signalStore(
  withPagedList<PaymentRow, PaymentFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: PAYMENT_TOPIC,
      defaultSort: 'docDate,desc',
      url: {
        filterKeys: ['from', 'to', 'q', 'status', 'kind', 'cashAccountId', 'supplierId'],
        sorts: ['docDate', 'docNo', 'createdAt'],
        readFilter: ({ from, to, q, status, kind, cashAccountId, supplierId }) => {
          const range = recentRange();
          return {
            from: isIsoDate(from) ? from : range.from,
            to: isIsoDate(to) ? to : range.to,
            ...(q === undefined ? {} : { q }),
            ...(isDocumentStatus(status) ? { status } : {}),
            ...(isPaymentKind(kind) ? { kind } : {}),
            ...(isUuid(cashAccountId) ? { cashAccountId } : {}),
            ...(isUuid(supplierId) ? { supplierId } : {}),
          };
        },
      },
      load: (query) =>
        api
          .get<OperationData, { 200: PageResultPaymentSummaryView }>({
            url: '/api/payments',
            query: toListParams(query),
          })
          .pipe(
            map((page) => ({
              ...page,
              items: page.items.map((row) => ({
                ...row,
                kindText: kindText(PAYMENT_KIND[row.kind], row.reversalOfId),
              })),
            })),
          ),
    };
  }),
);

const TRANSITIONS = {
  submit: { url: '/api/payments/{id}/submit' },
  approve: { url: '/api/payments/{id}/approve' },
  returnToDraft: { url: '/api/payments/{id}/return' },
  reverse: { url: '/api/payments/{id}/reverse' },
} as const;

/** Một phiếu chi đang mở. Thao tác `reverse` trả về phiếu đảo vừa lập. */
export const PaymentStore = signalStore(
  withDocument<PaymentView, PaymentWriteRequest, PaymentWriteRequest, 'reverse'>(() => {
    const api = inject(ApiClient);
    return {
      topic: PAYMENT_TOPIC,
      load: (id) => api.getWithETag<OperationData, { 200: PaymentView }>({ url: '/api/payments/{id}', path: { id } }),
      create: (body, key) =>
        api.postWithETag<OperationData, { 201: PaymentView }>(
          { url: '/api/payments', body },
          { context: withIdempotencyKey(key) },
        ),
      save: (id, body, ifMatch) =>
        api.putWithETag<OperationData, { 200: PaymentView }>(
          { url: '/api/payments/{id}', path: { id }, body },
          { ifMatch },
        ),
      remove: (id, ifMatch) =>
        api
          .delete<OperationData, { 204: void }>({ url: '/api/payments/{id}', path: { id } }, { ifMatch })
          .pipe(map(() => true)),
      transition: (id, action, ifMatch, key, { comment, exceptionReason }) =>
        api.postWithETag<OperationData, { 200: PaymentView }>(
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
      api.get<OperationData, { 200: DocumentHistoryEntry[] }>({ url: '/api/payments/{id}/history', path: { id } }),
  })),
);

/** Đợt chi lương và tạm ứng đang chờ phiếu chi. */
export const openPayables = (api: ApiClient): Observable<SalaryPayable[]> =>
  api.get<OperationData, { 200: SalaryPayable[] }>({ url: '/api/payments/payables' });

/** Khoản lương mà một phiếu chi đang trả. */
export const payableOf = (api: ApiClient, id: string): Observable<SalaryPayable> =>
  api.get<OperationData, { 200: SalaryPayable }>({ url: '/api/payments/{id}/payable', path: { id } });

/** Bảo hiểm, thuế thu nhập cá nhân còn phải nộp của tháng lương, theo pháp nhân chứa đơn vị. */
export const contributionsDue = (api: ApiClient, orgUnitId: string, month: string): Observable<ContributionAmounts> =>
  api.get<OperationData, { 200: ContributionAmounts }>({
    url: '/api/payments/contributions-due',
    query: { orgUnitId, month },
  });

export const taxDues = (api: ApiClient, period: string): Observable<TaxDuesView> =>
  api.get<OperationData, { 200: TaxDuesView }>({ url: '/api/payments/tax-dues', query: { period } });
