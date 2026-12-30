import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  AwaitingInvoicesView,
  DocumentHistoryEntry,
  DocumentStatus,
  PageResultSupplierCreditNoteSummaryView,
  PageResultSupplierInvoiceSummaryView,
  PurchasingSettingView,
  SupplierInvoiceKind,
  SupplierInvoiceSummaryView,
  SupplierInvoiceView,
  SupplierInvoiceWriteRequest,
} from '@api/generated';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withDocument, withPagedList } from '@core/state';
import { signalStore, withMethods } from '@ngrx/signals';
import { isIsoDate, recentRange } from '@shared/dates';
import { isDocumentStatus } from '@shared/document';
import type { MepRelatedDocument } from '@ui';
import { map, Observable } from 'rxjs';
import { isUuid } from '../common/lines';
import { INVOICE_KIND, paperNumber } from '../common/names';
import { ANY_DATE, FIRST_PAGE } from '../common/queries';

export const INVOICE_TOPIC = 'pur.supplier_invoice';

export const isInvoiceKind = (value: string | undefined): value is SupplierInvoiceKind =>
  value !== undefined && Object.hasOwn(INVOICE_KIND, value);

export interface InvoiceFilter {
  from: string;
  to: string;
  q?: string;
  status?: DocumentStatus;
  supplierId?: string;
  kind?: SupplierInvoiceKind;
}

/** Dòng của danh sách: số hóa đơn viết liền ký hiệu, loại kèm dấu phiếu đảo. */
export type InvoiceRow = SupplierInvoiceSummaryView & { paperNo: string; kindText: string };

export const InvoiceListStore = signalStore(
  withPagedList<InvoiceRow, InvoiceFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: INVOICE_TOPIC,
      defaultSort: 'docDate,desc',
      url: {
        filterKeys: ['from', 'to', 'q', 'status', 'supplierId', 'kind'],
        sorts: ['docDate', 'docNo', 'createdAt'],
        readFilter: ({ from, to, q, status, supplierId, kind }) => {
          const range = recentRange();
          return {
            from: isIsoDate(from) ? from : range.from,
            to: isIsoDate(to) ? to : range.to,
            ...(q === undefined ? {} : { q }),
            ...(isDocumentStatus(status) ? { status } : {}),
            ...(isUuid(supplierId) ? { supplierId } : {}),
            ...(isInvoiceKind(kind) ? { kind } : {}),
          };
        },
      },
      load: (query) =>
        api
          .get<OperationData, { 200: PageResultSupplierInvoiceSummaryView }>({
            url: '/api/supplier-invoices',
            query: toListParams(query),
          })
          .pipe(
            map((page) => ({
              ...page,
              items: page.items.map((row) => ({
                ...row,
                paperNo: paperNumber(row),
                kindText: `${INVOICE_KIND[row.kind]}${row.reversalOfId === null ? '' : ' (phiếu đảo)'}`,
              })),
            })),
          ),
    };
  }),
);

const TRANSITIONS = {
  submit: { url: '/api/supplier-invoices/{id}/submit' },
  approve: { url: '/api/supplier-invoices/{id}/approve' },
  returnToDraft: { url: '/api/supplier-invoices/{id}/return' },
  reverse: { url: '/api/supplier-invoices/{id}/reverse' },
} as const;

/** Một hóa đơn mua đang mở. Thao tác `reverse` trả về phiếu đảo vừa lập. */
export const InvoiceStore = signalStore(
  withDocument<SupplierInvoiceView, SupplierInvoiceWriteRequest, SupplierInvoiceWriteRequest, 'reverse'>(() => {
    const api = inject(ApiClient);
    return {
      topic: INVOICE_TOPIC,
      load: (id) =>
        api.getWithETag<OperationData, { 200: SupplierInvoiceView }>({
          url: '/api/supplier-invoices/{id}',
          path: { id },
        }),
      create: (body, key) =>
        api.postWithETag<OperationData, { 201: SupplierInvoiceView }>(
          { url: '/api/supplier-invoices', body },
          { context: withIdempotencyKey(key) },
        ),
      save: (id, body, ifMatch) =>
        api.putWithETag<OperationData, { 200: SupplierInvoiceView }>(
          { url: '/api/supplier-invoices/{id}', path: { id }, body },
          { ifMatch },
        ),
      remove: (id, ifMatch) =>
        api
          .delete<OperationData, { 204: void }>({ url: '/api/supplier-invoices/{id}', path: { id } }, { ifMatch })
          .pipe(map(() => true)),
      transition: (id, action, ifMatch, key, { comment, exceptionReason }) =>
        api.postWithETag<OperationData, { 200: SupplierInvoiceView }>(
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
      api.get<OperationData, { 200: DocumentHistoryEntry[] }>({
        url: '/api/supplier-invoices/{id}/history',
        path: { id },
      }),
    /** Các chứng từ giảm công nợ của hóa đơn. Cần `purchasing.supplier-credit-note:read`. */
    creditNotes: (supplierInvoiceId: string): Observable<MepRelatedDocument[]> =>
      api
        .get<OperationData, { 200: PageResultSupplierCreditNoteSummaryView }>({
          url: '/api/supplier-credit-notes',
          query: { ...ANY_DATE, supplierInvoiceId, sort: 'docDate,asc', ...FIRST_PAGE },
        })
        .pipe(
          map(({ items }) =>
            items.map(({ id, status }) => ({ type: 'SUPPLIER_CREDIT_NOTE', id, status, canOpen: true })),
          ),
        ),
  })),
);

/** Hàng đã nhận chờ hóa đơn, gom theo nhà cung cấp và đơn vị. */
export const awaitingInvoices = (api: ApiClient): Observable<AwaitingInvoicesView> =>
  api.get<OperationData, { 200: AwaitingInvoicesView }>({ url: '/api/receipt-lines/awaiting-invoice' });

/** Dung sai giá của doanh nghiệp, phần trăm. */
export const priceTolerance = (api: ApiClient): Observable<string> =>
  api
    .get<OperationData, { 200: PurchasingSettingView }>({ url: '/api/purchasing-settings' })
    .pipe(map(({ priceTolerancePercent }) => priceTolerancePercent));
