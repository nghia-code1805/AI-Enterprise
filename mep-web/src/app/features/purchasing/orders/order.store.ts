import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  DocumentHistoryEntry,
  DocumentStatus,
  GoodsReceiptLineView,
  PageResultGoodsReceiptLineView,
  PageResultPurchaseOrderSummaryView,
  PageResultStockMoveSummaryView,
  PageResultSupplierCreditNoteSummaryView,
  PageResultSupplierInvoiceSummaryView,
  PurchaseOrderFromRequisitionRequest,
  PurchaseOrderSummaryView,
  PurchaseOrderView,
  PurchaseOrderWriteRequest,
  ReceiptProgress,
} from '@api/generated';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withDocument, withPagedList } from '@core/state';
import { signalStore, withMethods } from '@ngrx/signals';
import { isIsoDate, recentRange } from '@shared/dates';
import { isDocumentStatus } from '@shared/document';
import type { MepRelatedDocument } from '@ui';
import { map, Observable } from 'rxjs';
import { isUuid } from '../common/lines';
import { ANY_DATE, FIRST_PAGE } from '../common/queries';

const TOPIC = 'pur.purchase_order';

export interface OrderFilter {
  from: string;
  to: string;
  q?: string;
  status?: DocumentStatus;
  supplierId?: string;
  /** Đã duyệt, chưa đóng, còn hàng chưa nhận. */
  awaitingReceipt?: 'true';
}

/** Dòng của danh sách: thêm một ô gộp tình trạng nhận hàng và việc đã đóng đơn. */
export type OrderRow = PurchaseOrderSummaryView & { receiving: ReceiptProgress | 'CLOSED' };

export const OrderListStore = signalStore(
  withPagedList<OrderRow, OrderFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      defaultSort: 'docDate,desc',
      url: {
        filterKeys: ['from', 'to', 'q', 'status', 'supplierId', 'awaitingReceipt'],
        sorts: ['docDate', 'docNo', 'createdAt'],
        readFilter: ({ from, to, q, status, supplierId, awaitingReceipt }) => {
          const range = recentRange();
          return {
            from: isIsoDate(from) ? from : range.from,
            to: isIsoDate(to) ? to : range.to,
            ...(q === undefined ? {} : { q }),
            ...(isDocumentStatus(status) ? { status } : {}),
            ...(isUuid(supplierId) ? { supplierId } : {}),
            ...(awaitingReceipt === 'true' ? { awaitingReceipt } : {}),
          };
        },
      },
      load: (query) =>
        api
          .get<OperationData, { 200: PageResultPurchaseOrderSummaryView }>({
            url: '/api/purchase-orders',
            query: toListParams(query),
          })
          .pipe(
            map((page) => ({
              ...page,
              items: page.items.map((row) => ({ ...row, receiving: row.closed ? 'CLOSED' : row.receiptProgress })),
            })),
          ),
    };
  }),
);

/** Lập tay, hoặc chép dòng từ một đề nghị mua đã duyệt. */
export type NewOrder = { manual: PurchaseOrderWriteRequest } | { requisition: PurchaseOrderFromRequisitionRequest };

const TRANSITIONS = {
  submit: { url: '/api/purchase-orders/{id}/submit' },
  approve: { url: '/api/purchase-orders/{id}/approve' },
  returnToDraft: { url: '/api/purchase-orders/{id}/return' },
  close: { url: '/api/purchase-orders/{id}/close' },
} as const;

/** Một đơn mua đang mở. */
export const OrderStore = signalStore(
  withDocument<PurchaseOrderView, PurchaseOrderWriteRequest, NewOrder, 'close'>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      load: (id) =>
        api.getWithETag<OperationData, { 200: PurchaseOrderView }>({ url: '/api/purchase-orders/{id}', path: { id } }),
      create: (order, key) =>
        api.postWithETag<OperationData, { 201: PurchaseOrderView }>(
          'manual' in order
            ? { url: '/api/purchase-orders', body: order.manual }
            : { url: '/api/purchase-orders/from-requisition', body: order.requisition },
          { context: withIdempotencyKey(key) },
        ),
      save: (id, body, ifMatch) =>
        api.putWithETag<OperationData, { 200: PurchaseOrderView }>(
          { url: '/api/purchase-orders/{id}', path: { id }, body },
          { ifMatch },
        ),
      remove: (id, ifMatch) =>
        api
          .delete<OperationData, { 204: void }>({ url: '/api/purchase-orders/{id}', path: { id } }, { ifMatch })
          .pipe(map(() => true)),
      transition: (id, action, ifMatch, key, { comment, exceptionReason }) =>
        api.postWithETag<OperationData, { 200: PurchaseOrderView }>(
          {
            ...TRANSITIONS[action],
            path: { id },
            body:
              action === 'approve'
                ? { comment, exceptionReason }
                : action === 'close'
                  ? { reason: comment }
                  : { comment },
          },
          { context: withIdempotencyKey(key), ...(action === 'submit' || ifMatch === null ? {} : { ifMatch }) },
        ),
    };
  }),
  withMethods((_store, api = inject(ApiClient)) => ({
    history: (id: string): Observable<DocumentHistoryEntry[]> =>
      api.get<OperationData, { 200: DocumentHistoryEntry[] }>({
        url: '/api/purchase-orders/{id}/history',
        path: { id },
      }),
    /** Các lần nhận hàng còn hiệu lực của đơn, và bước còn thiếu của từng lần. Cần `purchasing.supplier-invoice:read`. */
    receipts: (purchaseOrderId: string): Observable<GoodsReceiptLineView[]> =>
      api
        .get<OperationData, { 200: PageResultGoodsReceiptLineView }>({
          url: '/api/receipt-lines',
          query: { purchaseOrderId, ...FIRST_PAGE },
        })
        .pipe(map(({ items }) => items)),
    /** Phiếu nhập, phiếu trả hàng lập từ đơn. Cần `inventory.stock-move:read`. */
    moves: (sourceDocId: string): Observable<MepRelatedDocument[]> =>
      api
        .get<OperationData, { 200: PageResultStockMoveSummaryView }>({
          url: '/api/stock-moves',
          query: { ...ANY_DATE, sourceDocId, sort: 'docDate,asc', ...FIRST_PAGE },
        })
        .pipe(
          map(({ items }) =>
            items.map(({ id, status, direction }) => ({
              type: direction === 'RECEIPT' ? 'STOCK_RECEIPT' : 'STOCK_ISSUE',
              id,
              status,
              canOpen: true,
            })),
          ),
        ),
    /** Hóa đơn mua có hàng của đơn. Cần `purchasing.supplier-invoice:read`. */
    invoices: (purchaseOrderId: string): Observable<MepRelatedDocument[]> =>
      api
        .get<OperationData, { 200: PageResultSupplierInvoiceSummaryView }>({
          url: '/api/supplier-invoices',
          query: { ...ANY_DATE, purchaseOrderId, sort: 'docDate,asc', ...FIRST_PAGE },
        })
        .pipe(
          map(({ items }) => items.map(({ id, status }) => ({ type: 'SUPPLIER_INVOICE', id, status, canOpen: true }))),
        ),
    /** Chứng từ giảm công nợ cho hàng của đơn. Cần `purchasing.supplier-credit-note:read`. */
    creditNotes: (purchaseOrderId: string): Observable<MepRelatedDocument[]> =>
      api
        .get<OperationData, { 200: PageResultSupplierCreditNoteSummaryView }>({
          url: '/api/supplier-credit-notes',
          query: { ...ANY_DATE, purchaseOrderId, sort: 'docDate,asc', ...FIRST_PAGE },
        })
        .pipe(
          map(({ items }) =>
            items.map(({ id, status }) => ({ type: 'SUPPLIER_CREDIT_NOTE', id, status, canOpen: true })),
          ),
        ),
  })),
);
