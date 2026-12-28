import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  DocumentHistoryEntry,
  DocumentStatus,
  PageResultSalesOrderSummaryView,
  SalesOrderShortageView,
  SalesOrderSubmitView,
  SalesOrderSummaryView,
  SalesOrderView,
  SalesOrderWriteRequest,
} from '@api/generated';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withDocument, withPagedList } from '@core/state';
import { signalStore, withMethods } from '@ngrx/signals';
import { isIsoDate, monthEnd, monthStart, vietnamToday } from '@shared/dates';
import { isDocumentStatus } from '@shared/document';
import { map, Observable } from 'rxjs';

const TOPIC = 'sal.sales_order';
const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;

export interface OrderFilter {
  from: string;
  to: string;
  q?: string;
  status?: DocumentStatus;
  customerId?: string;
}

/** Từ đầu tháng trước tới cuối tháng này. */
export function defaultRange(): { from: string; to: string } {
  const today = vietnamToday();
  return { from: monthStart(today, -1), to: monthEnd(today) };
}

/** Mười hai tháng gần đây, tính cả tháng này. */
export function lastYear(): { from: string; to: string } {
  const today = vietnamToday();
  return { from: monthStart(today, -11), to: monthEnd(today) };
}

/** Danh sách đơn bán; bộ lọc, trang và thứ tự nằm trên địa chỉ trang. Khoảng ngày luôn có vì lõi bắt buộc. */
export const OrderListStore = signalStore(
  withPagedList<SalesOrderSummaryView, OrderFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      defaultSort: 'docDate,desc',
      url: {
        filterKeys: ['from', 'to', 'q', 'status', 'customerId'],
        sorts: ['docDate', 'docNo', 'createdAt'],
        readFilter: ({ from, to, q, status, customerId }) => {
          const range = defaultRange();
          return {
            from: isIsoDate(from) ? from : range.from,
            to: isIsoDate(to) ? to : range.to,
            ...(q === undefined ? {} : { q }),
            ...(isDocumentStatus(status) ? { status } : {}),
            ...(customerId !== undefined && UUID.test(customerId) ? { customerId } : {}),
          };
        },
      },
      load: (query) =>
        api.get<OperationData, { 200: PageResultSalesOrderSummaryView }>({
          url: '/api/sales-orders',
          query: toListParams(query),
        }),
    };
  }),
);

/** Đơn đang mở. `shortages` chỉ có ở phản hồi của lần gửi duyệt: mặt hàng thiếu so với số bán được. */
export type OpenOrder = SalesOrderView & { shortages?: readonly SalesOrderShortageView[] };

const TRANSITIONS = {
  approve: { url: '/api/sales-orders/{id}/approve' },
  returnToDraft: { url: '/api/sales-orders/{id}/return' },
  close: { url: '/api/sales-orders/{id}/close' },
} as const;

/** Một đơn bán đang mở. */
export const OrderStore = signalStore(
  withDocument<OpenOrder, SalesOrderWriteRequest, SalesOrderWriteRequest, 'close'>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      load: (id) =>
        api.getWithETag<OperationData, { 200: SalesOrderView }>({ url: '/api/sales-orders/{id}', path: { id } }),
      create: (body, key) =>
        api.postWithETag<OperationData, { 201: SalesOrderView }>(
          { url: '/api/sales-orders', body },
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
  })),
);
