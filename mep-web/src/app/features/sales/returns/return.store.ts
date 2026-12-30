import { inject } from '@angular/core';
import { ApiClient, DownloadedFile, OperationData } from '@api/api-client';
import type {
  DocumentHistoryEntry,
  DocumentStatus,
  EInvoiceStatus,
  PageResultSalesInvoiceSummaryView,
  PageResultSalesReturnSummaryView,
  ReturnableLine,
  SalesInvoiceSummaryView,
  SalesInvoiceView,
  SalesReturnCreateRequest,
  SalesReturnKind,
  SalesReturnSummaryView,
  SalesReturnView,
} from '@api/generated';
import { ANY_DATE, isUuid } from '@core/documents';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withDocument, withPagedList } from '@core/state';
import { signalStore, withMethods } from '@ngrx/signals';
import { isIsoDate, recentRange } from '@shared/dates';
import { isDocumentStatus } from '@shared/document';
import { forkJoin, map, Observable } from 'rxjs';
import { einvoiceNumber, isEInvoiceStatus, IssueState, issueState } from '../common/einvoice';
import { RETURN_KIND } from '../common/names';

export const RETURN_TOPIC = 'sal.sales_return';

const isReturnKind = (value: string | undefined): value is SalesReturnKind =>
  value !== undefined && Object.hasOwn(RETURN_KIND, value);

export interface ReturnFilter {
  from: string;
  to: string;
  q?: string;
  status?: DocumentStatus;
  kind?: SalesReturnKind;
  einvoiceStatus?: EInvoiceStatus;
  customerId?: string;
}

export type ReturnRow = SalesReturnSummaryView & { paperNo: string; issue: IssueState | null; kindText: string };

export const ReturnListStore = signalStore(
  withPagedList<ReturnRow, ReturnFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: RETURN_TOPIC,
      defaultSort: 'docDate,desc',
      url: {
        filterKeys: ['from', 'to', 'q', 'status', 'kind', 'einvoiceStatus', 'customerId'],
        sorts: ['docDate', 'docNo', 'createdAt'],
        readFilter: ({ from, to, q, status, kind, einvoiceStatus, customerId }) => {
          const range = recentRange();
          return {
            from: isIsoDate(from) ? from : range.from,
            to: isIsoDate(to) ? to : range.to,
            ...(q === undefined ? {} : { q }),
            ...(isDocumentStatus(status) ? { status } : {}),
            ...(isReturnKind(kind) ? { kind } : {}),
            ...(isEInvoiceStatus(einvoiceStatus) ? { einvoiceStatus } : {}),
            ...(isUuid(customerId) ? { customerId } : {}),
          };
        },
      },
      load: (query) =>
        api
          .get<OperationData, { 200: PageResultSalesReturnSummaryView }>({
            url: '/api/sales-returns',
            query: toListParams(query),
          })
          .pipe(
            map((page) => ({
              ...page,
              items: page.items.map((row) => ({
                ...row,
                paperNo: einvoiceNumber(row),
                issue: issueState(row, row.cancelledAt !== null),
                kindText: RETURN_KIND[row.kind],
              })),
            })),
          ),
    };
  }),
);

const TRANSITIONS = {
  submit: { url: '/api/sales-returns/{id}/submit' },
  approve: { url: '/api/sales-returns/{id}/approve' },
  returnToDraft: { url: '/api/sales-returns/{id}/return' },
  reissue: { url: '/api/sales-returns/{id}/reissue' },
  cancel: { url: '/api/sales-returns/{id}/cancel' },
} as const;

/** Một chứng từ trả lại, giảm giá đang mở. */
export const ReturnStore = signalStore(
  withDocument<SalesReturnView, SalesReturnCreateRequest, SalesReturnCreateRequest, 'reissue' | 'cancel'>(() => {
    const api = inject(ApiClient);
    return {
      topic: RETURN_TOPIC,
      load: (id) =>
        api.getWithETag<OperationData, { 200: SalesReturnView }>({ url: '/api/sales-returns/{id}', path: { id } }),
      create: (body, key) =>
        api.postWithETag<OperationData, { 201: SalesReturnView }>(
          { url: '/api/sales-returns', body },
          { context: withIdempotencyKey(key) },
        ),
      // Loại và hóa đơn gốc không đổi sau khi lập.
      save: (id, { docDate, warehouseId, reason, lines }, ifMatch) =>
        api.putWithETag<OperationData, { 200: SalesReturnView }>(
          { url: '/api/sales-returns/{id}', path: { id }, body: { docDate, warehouseId, reason, lines } },
          { ifMatch },
        ),
      remove: (id, ifMatch) =>
        api
          .delete<OperationData, { 204: void }>({ url: '/api/sales-returns/{id}', path: { id } }, { ifMatch })
          .pipe(map(() => true)),
      transition: (id, action, ifMatch, key, { comment, exceptionReason }) =>
        api.postWithETag<OperationData, { 200: SalesReturnView }>(
          {
            ...TRANSITIONS[action],
            path: { id },
            ...(action === 'reissue'
              ? {}
              : {
                  body:
                    action === 'approve'
                      ? { comment, exceptionReason }
                      : action === 'cancel'
                        ? { reason: comment }
                        : { comment },
                }),
          },
          {
            context: withIdempotencyKey(key),
            ...(action === 'submit' || ifMatch === null ? {} : { ifMatch }),
          },
        ),
    };
  }),
  withMethods((_store, api = inject(ApiClient)) => ({
    history: (id: string): Observable<DocumentHistoryEntry[]> =>
      api.get<OperationData, { 200: DocumentHistoryEntry[] }>({
        url: '/api/sales-returns/{id}/history',
        path: { id },
      }),
    xml: (id: string): Observable<DownloadedFile> =>
      api.download({ url: '/api/sales-returns/{id}/einvoice-xml', path: { id } }),
  })),
);

/** Hóa đơn gốc và phần còn trả lại, giảm giá được của từng dòng. */
export interface ReturnSource {
  invoice: SalesInvoiceView;
  remaining: ReadonlyMap<string, ReturnableLine>;
}

export const returnSource = (api: ApiClient, invoiceId: string): Observable<ReturnSource> =>
  forkJoin({
    invoice: api.get<OperationData, { 200: SalesInvoiceView }>({
      url: '/api/sales-invoices/{id}',
      path: { id: invoiceId },
    }),
    lines: api.get<OperationData, { 200: ReturnableLine[] }>({
      url: '/api/sales-returns/returnable-lines',
      query: { invoiceId },
    }),
  }).pipe(
    map(({ invoice, lines }) => ({ invoice, remaining: new Map(lines.map((line) => [line.invoiceLineId, line])) })),
  );

/** Hóa đơn trả lại được: hóa đơn bán hàng đã phát hành và ghi sổ, chưa bị thay thế. */
export const returnableInvoices = (api: ApiClient, q: string): Observable<SalesInvoiceSummaryView[]> =>
  api
    .get<OperationData, { 200: PageResultSalesInvoiceSummaryView }>({
      url: '/api/sales-invoices',
      query: { ...ANY_DATE, q, kind: 'GOODS', status: 'POSTED', sort: 'docDate,desc', page: 0, size: 20 },
    })
    .pipe(map(({ items }) => items.filter(({ replacementId }) => replacementId === null)));
