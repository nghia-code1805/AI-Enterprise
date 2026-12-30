import { inject } from '@angular/core';
import { ApiClient, DownloadedFile, OperationData } from '@api/api-client';
import type {
  AwaitingSalesInvoicesView,
  CustomerView,
  DeliveryLineView,
  DocumentHistoryEntry,
  DocumentStatus,
  EInvoiceStatus,
  InvoiceKind,
  PageResultDeliveryLineView,
  PageResultSalesInvoiceSummaryView,
  PageResultSalesReturnSummaryView,
  SalesInvoiceReplacementRequest,
  SalesInvoiceSummaryView,
  SalesInvoiceView,
  SalesInvoiceWriteRequest,
} from '@api/generated';
import { ANY_DATE, FIRST_PAGE, isUuid } from '@core/documents';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withDocument, withPagedList } from '@core/state';
import { signalStore, withMethods } from '@ngrx/signals';
import { isIsoDate, recentRange } from '@shared/dates';
import { isDocumentStatus } from '@shared/document';
import type { MepRelatedDocument } from '@ui';
import { map, Observable } from 'rxjs';
import { einvoiceNumber, isEInvoiceStatus, IssueState, issueState } from '../common/einvoice';
import { INVOICE_KIND } from '../common/names';

export const INVOICE_TOPIC = 'sal.invoice';

export const isInvoiceKind = (value: string | undefined): value is InvoiceKind =>
  value !== undefined && Object.hasOwn(INVOICE_KIND, value);

export interface InvoiceFilter {
  from: string;
  to: string;
  q?: string;
  status?: DocumentStatus;
  kind?: InvoiceKind;
  einvoiceStatus?: EInvoiceStatus;
  customerId?: string;
}

/** Dòng của danh sách: số hóa đơn điện tử viết liền ký hiệu, việc phát hành, và loại kèm dấu hóa đơn thay thế. */
export type InvoiceRow = SalesInvoiceSummaryView & { paperNo: string; issue: IssueState | null; kindText: string };

export const InvoiceListStore = signalStore(
  withPagedList<InvoiceRow, InvoiceFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: INVOICE_TOPIC,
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
            ...(isInvoiceKind(kind) ? { kind } : {}),
            ...(isEInvoiceStatus(einvoiceStatus) ? { einvoiceStatus } : {}),
            ...(isUuid(customerId) ? { customerId } : {}),
          };
        },
      },
      load: (query) =>
        api
          .get<OperationData, { 200: PageResultSalesInvoiceSummaryView }>({
            url: '/api/sales-invoices',
            query: toListParams(query),
          })
          .pipe(
            map((page) => ({
              ...page,
              items: page.items.map((row) => ({
                ...row,
                paperNo: einvoiceNumber(row),
                issue: issueState(row, row.cancelledAt !== null),
                kindText: `${INVOICE_KIND[row.kind]}${row.replacesId === null ? '' : ' (thay thế)'}`,
              })),
            })),
          ),
    };
  }),
);

/** Nội dung của bản nháp: hóa đơn thường, hoặc hóa đơn thay thế (chỉ sửa giá, thuế và lý do). */
export type InvoiceChanges =
  { content: SalesInvoiceWriteRequest } | { replacement: SalesInvoiceReplacementRequest; replaces: string };

/** Chứng từ trả lại, giảm giá của hóa đơn; đã hủy thì không còn giữ chỗ trên hóa đơn. */
export type ReturnOfInvoice = MepRelatedDocument & { cancelled: boolean };

const TRANSITIONS = {
  submit: { url: '/api/sales-invoices/{id}/submit' },
  approve: { url: '/api/sales-invoices/{id}/approve' },
  returnToDraft: { url: '/api/sales-invoices/{id}/return' },
  reissue: { url: '/api/sales-invoices/{id}/reissue' },
  cancel: { url: '/api/sales-invoices/{id}/cancel' },
} as const;

/** Một hóa đơn bán đang mở. */
export const InvoiceStore = signalStore(
  withDocument<SalesInvoiceView, InvoiceChanges, InvoiceChanges, 'reissue' | 'cancel'>(() => {
    const api = inject(ApiClient);
    return {
      topic: INVOICE_TOPIC,
      load: (id) =>
        api.getWithETag<OperationData, { 200: SalesInvoiceView }>({ url: '/api/sales-invoices/{id}', path: { id } }),
      create: (changes, key) =>
        api.postWithETag<OperationData, { 201: SalesInvoiceView }>(
          'content' in changes
            ? { url: '/api/sales-invoices', body: changes.content }
            : {
                url: '/api/sales-invoices/{id}/replace',
                path: { id: changes.replaces },
                body: changes.replacement,
              },
          { context: withIdempotencyKey(key) },
        ),
      save: (id, changes, ifMatch) =>
        api.putWithETag<OperationData, { 200: SalesInvoiceView }>(
          'content' in changes
            ? { url: '/api/sales-invoices/{id}', path: { id }, body: changes.content }
            : { url: '/api/sales-invoices/{id}/replacement', path: { id }, body: changes.replacement },
          { ifMatch },
        ),
      remove: (id, ifMatch) =>
        api
          .delete<OperationData, { 204: void }>({ url: '/api/sales-invoices/{id}', path: { id } }, { ifMatch })
          .pipe(map(() => true)),
      transition: (id, action, ifMatch, key, { comment, exceptionReason }) =>
        api.postWithETag<OperationData, { 200: SalesInvoiceView }>(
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
        url: '/api/sales-invoices/{id}/history',
        path: { id },
      }),
    xml: (id: string): Observable<DownloadedFile> =>
      api.download({ url: '/api/sales-invoices/{id}/einvoice-xml', path: { id } }),
    /** Hàng trả lại, giảm giá của hóa đơn. Cần `sales.return:read`. */
    returns: (invoiceId: string): Observable<ReturnOfInvoice[]> =>
      api
        .get<OperationData, { 200: PageResultSalesReturnSummaryView }>({
          url: '/api/sales-returns',
          query: { ...ANY_DATE, invoiceId, sort: 'docDate,asc', ...FIRST_PAGE },
        })
        .pipe(
          map(({ items }) =>
            items.map(({ id, status, cancelledAt }) => ({
              type: 'SALES_RETURN',
              id,
              status,
              canOpen: true,
              cancelled: cancelledAt !== null,
            })),
          ),
        ),
  })),
);

export const invoiceOf = (api: ApiClient, id: string): Observable<SalesInvoiceView> =>
  api.get<OperationData, { 200: SalesInvoiceView }>({ url: '/api/sales-invoices/{id}', path: { id } });

/** Người mua theo danh mục hiện nay. Cần `masterdata.customer:read`. */
export const customerOf = (api: ApiClient, id: string): Observable<CustomerView> =>
  api.get<OperationData, { 200: CustomerView }>({ url: '/api/customers/{id}', path: { id } });

/** Hàng đã giao chờ hóa đơn, gom theo khách hàng và đơn vị. */
export const awaitingInvoices = (api: ApiClient): Observable<AwaitingSalesInvoicesView> =>
  api.get<OperationData, { 200: AwaitingSalesInvoicesView }>({ url: '/api/delivery-lines/awaiting-invoice' });

/** Các dòng đã giao chưa lập hóa đơn hết của một khách hàng, giao trước đứng trước, tối đa 200 (bằng số dòng nhiều nhất của hóa đơn). */
export const openDeliveries = (
  api: ApiClient,
  customerId: string,
): Observable<{ lines: DeliveryLineView[]; total: number }> =>
  api
    .get<OperationData, { 200: PageResultDeliveryLineView }>({
      url: '/api/delivery-lines',
      query: { customerId, ...FIRST_PAGE },
    })
    .pipe(map(({ items, totalItems }) => ({ lines: items, total: totalItems })));
