import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  DeliveryLineView,
  DeliveryProgress,
  DocumentHistoryEntry,
  DocumentStatus,
  PageResultDeliveryLineView,
  PageResultSalesInvoiceSummaryView,
  PageResultSalesOrderSummaryView,
  PageResultSalesReturnSummaryView,
  SalesOrderFromQuotationRequest,
  SalesOrderShortageView,
  SalesOrderSubmitView,
  SalesOrderSummaryView,
  SalesOrderView,
  SalesOrderWriteRequest,
} from '@api/generated';
import { ANY_DATE, FIRST_PAGE, isUuid, stockMovesOf } from '@core/documents';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withDocument, withPagedList } from '@core/state';
import { signalStore, withMethods } from '@ngrx/signals';
import { isIsoDate, recentRange } from '@shared/dates';
import { isDocumentStatus } from '@shared/document';
import type { MepRelatedDocument } from '@ui';
import { map, Observable } from 'rxjs';

const TOPIC = 'sal.sales_order';

export interface OrderFilter {
  from: string;
  to: string;
  q?: string;
  status?: DocumentStatus;
  customerId?: string;
  /** Đã duyệt, chưa đóng, còn hàng chưa giao. */
  awaitingDelivery?: 'true';
}

/** Dòng của danh sách: thêm một ô gộp tình trạng giao hàng và việc đã đóng đơn. */
export type OrderRow = SalesOrderSummaryView & { delivering: DeliveryProgress | 'CLOSED' };

/** Danh sách đơn bán; bộ lọc, trang và thứ tự nằm trên địa chỉ trang. Khoảng ngày luôn có vì lõi bắt buộc. */
export const OrderListStore = signalStore(
  withPagedList<OrderRow, OrderFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      defaultSort: 'docDate,desc',
      url: {
        filterKeys: ['from', 'to', 'q', 'status', 'customerId', 'awaitingDelivery'],
        sorts: ['docDate', 'docNo', 'createdAt'],
        readFilter: ({ from, to, q, status, customerId, awaitingDelivery }) => {
          const range = recentRange();
          return {
            from: isIsoDate(from) ? from : range.from,
            to: isIsoDate(to) ? to : range.to,
            ...(q === undefined ? {} : { q }),
            ...(isDocumentStatus(status) ? { status } : {}),
            ...(isUuid(customerId) ? { customerId } : {}),
            ...(awaitingDelivery === 'true' ? { awaitingDelivery } : {}),
          };
        },
      },
      load: (query) =>
        api
          .get<OperationData, { 200: PageResultSalesOrderSummaryView }>({
            url: '/api/sales-orders',
            query: toListParams(query),
          })
          .pipe(
            map((page) => ({
              ...page,
              items: page.items.map((row) => ({ ...row, delivering: row.closed ? 'CLOSED' : row.deliveryProgress })),
            })),
          ),
    };
  }),
);

/** Đơn đang mở. `shortages` chỉ có ở phản hồi của lần gửi duyệt: mặt hàng thiếu so với số bán được. */
export type OpenOrder = SalesOrderView & { shortages?: readonly SalesOrderShortageView[] };

/** Lập tay, hoặc chép dòng từ một báo giá đã duyệt. */
export type NewOrder = { manual: SalesOrderWriteRequest } | { quotation: SalesOrderFromQuotationRequest };

const TRANSITIONS = {
  approve: { url: '/api/sales-orders/{id}/approve' },
  returnToDraft: { url: '/api/sales-orders/{id}/return' },
  close: { url: '/api/sales-orders/{id}/close' },
} as const;

/** Một đơn bán đang mở. */
export const OrderStore = signalStore(
  withDocument<OpenOrder, SalesOrderWriteRequest, NewOrder, 'close'>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      load: (id) =>
        api.getWithETag<OperationData, { 200: SalesOrderView }>({ url: '/api/sales-orders/{id}', path: { id } }),
      create: (order, key) =>
        api.postWithETag<OperationData, { 201: SalesOrderView }>(
          'manual' in order
            ? { url: '/api/sales-orders', body: order.manual }
            : { url: '/api/sales-orders/from-quotation', body: order.quotation },
          { context: withIdempotencyKey(key) },
        ),
      save: (id, body, ifMatch) =>
        api.putWithETag<OperationData, { 200: SalesOrderView }>(
          { url: '/api/sales-orders/{id}', path: { id }, body },
          { ifMatch },
        ),
      remove: (id, ifMatch) =>
        api
          .delete<OperationData, { 204: void }>({ url: '/api/sales-orders/{id}', path: { id } }, { ifMatch })
          .pipe(map(() => true)),
      transition: (id, action, ifMatch, key, { comment, exceptionReason }) => {
        const context = withIdempotencyKey(key);
        if (action === 'submit') {
          return api
            .postWithETag<OperationData, { 200: SalesOrderSubmitView }>(
              { url: '/api/sales-orders/{id}/submit', path: { id }, body: { comment } },
              { context },
            )
            .pipe(map((result) => ({ ...result, body: { ...result.body.order, shortages: result.body.shortages } })));
        }
        const body =
          action === 'approve' ? { comment, exceptionReason } : action === 'close' ? { reason: comment } : { comment };
        return api.postWithETag<OperationData, { 200: SalesOrderView }>(
          { ...TRANSITIONS[action], path: { id }, body },
          { context, ...(ifMatch === null ? {} : { ifMatch }) },
        );
      },
    };
  }),
  withMethods((_store, api = inject(ApiClient)) => ({
    history: (id: string): Observable<DocumentHistoryEntry[]> =>
      api.get<OperationData, { 200: DocumentHistoryEntry[] }>({
        url: '/api/sales-orders/{id}/history',
        path: { id },
      }),
    /** Các lần giao hàng còn hiệu lực của đơn. Cần `sales.invoice:read`. */
    deliveries: (salesOrderId: string): Observable<DeliveryLineView[]> =>
      api
        .get<OperationData, { 200: PageResultDeliveryLineView }>({
          url: '/api/delivery-lines',
          query: { salesOrderId, ...FIRST_PAGE },
        })
        .pipe(map(({ items }) => items)),
    /** Phiếu xuất lập từ đơn. Cần `inventory.stock-move:read`. */
    moves: (sourceDocId: string): Observable<MepRelatedDocument[]> => stockMovesOf(api, sourceDocId),
    /** Hóa đơn bán có hàng của đơn. Cần `sales.invoice:read`. */
    invoices: (salesOrderId: string): Observable<MepRelatedDocument[]> =>
      api
        .get<OperationData, { 200: PageResultSalesInvoiceSummaryView }>({
          url: '/api/sales-invoices',
          query: { ...ANY_DATE, salesOrderId, sort: 'docDate,asc', ...FIRST_PAGE },
        })
        .pipe(
          map(({ items }) => items.map(({ id, status }) => ({ type: 'SALES_INVOICE', id, status, canOpen: true }))),
        ),
    /** Hàng trả lại, giảm giá cho hàng của đơn. Cần `sales.return:read`. */
    returns: (salesOrderId: string): Observable<MepRelatedDocument[]> =>
      api
        .get<OperationData, { 200: PageResultSalesReturnSummaryView }>({
          url: '/api/sales-returns',
          query: { ...ANY_DATE, salesOrderId, sort: 'docDate,asc', ...FIRST_PAGE },
        })
        .pipe(map(({ items }) => items.map(({ id, status }) => ({ type: 'SALES_RETURN', id, status, canOpen: true })))),
  })),
);
