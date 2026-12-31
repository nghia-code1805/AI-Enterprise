import { inject, Injectable } from '@angular/core';
import { ApiClient, DownloadedFile, OperationData } from '@api/api-client';
import type {
  PageResultTransferOrderSummaryView,
  TransferCandidateView,
  TransferExportResultView,
  TransferOrderCreateRequest,
  TransferOrderSummaryView,
  TransferOrderView,
  TransferStatus,
} from '@api/generated';
import { isUuid } from '@core/documents';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withPagedList, withRecord } from '@core/state';
import { signalStore } from '@ngrx/signals';
import { map, Observable, throwError } from 'rxjs';
import { isTransferStatus, TRANSFER_KIND } from '../common/names';

export const TRANSFER_TOPIC = 'fin.transfer_order';

export interface TransferFilter {
  q?: string;
  status?: TransferStatus;
  cashAccountId?: string;
}

export type TransferRow = TransferOrderSummaryView & { kindText: string };

export const TransferOrderListStore = signalStore(
  withPagedList<TransferRow, TransferFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: TRANSFER_TOPIC,
      defaultSort: 'code,desc',
      url: {
        filterKeys: ['q', 'status', 'cashAccountId'],
        sorts: ['code', 'orderDate', 'createdAt'],
        readFilter: ({ q, status, cashAccountId }) => ({
          ...(q === undefined ? {} : { q }),
          ...(isTransferStatus(status) ? { status } : {}),
          ...(isUuid(cashAccountId) ? { cashAccountId } : {}),
        }),
      },
      load: (query) =>
        api
          .get<OperationData, { 200: PageResultTransferOrderSummaryView }>({
            url: '/api/transfer-orders',
            query: toListParams(query),
          })
          .pipe(
            map((page) => ({
              ...page,
              items: page.items.map((order) => ({ ...order, kindText: TRANSFER_KIND[order.kind] })),
            })),
          ),
    };
  }),
);

/** Một lệnh đang mở. `fail` nhận id của dòng ở `data`; cả hai thao tác nhận lý do ở `comment`. */
export const TransferOrderStore = signalStore(
  withRecord<TransferOrderView, never, 'cancel' | 'fail', TransferOrderCreateRequest>(() => {
    const api = inject(ApiClient);
    return {
      topic: TRANSFER_TOPIC,
      load: (id) =>
        api.getWithETag<OperationData, { 200: TransferOrderView }>({ url: '/api/transfer-orders/{id}', path: { id } }),
      create: (body, key) =>
        api.postWithETag<OperationData, { 201: TransferOrderView }>(
          { url: '/api/transfer-orders', body },
          { context: withIdempotencyKey(key) },
        ),
      save: () => throwError(() => new Error('Lệnh chuyển tiền không sửa được: hủy rồi lập lại.')),
      transition: (id, action, ifMatch, key, { comment, data }) =>
        api.postWithETag<OperationData, { 200: TransferOrderView }>(
          action === 'cancel'
            ? { url: '/api/transfer-orders/{id}/cancel', path: { id }, body: { reason: comment } }
            : {
                url: '/api/transfer-orders/{id}/lines/{lineId}/fail',
                path: { id, lineId: data },
                body: { reason: comment },
              },
          { context: withIdempotencyKey(key), ...(ifMatch === null ? {} : { ifMatch }) },
        ),
    };
  }),
);

@Injectable({ providedIn: 'root' })
export class TransferOrders {
  private readonly api = inject(ApiClient);

  /** Phiếu chi của quỹ còn đưa vào lệnh được. */
  candidates(cashAccountId: string): Observable<TransferCandidateView[]> {
    return this.api.get<OperationData, { 200: TransferCandidateView[] }>({
      url: '/api/transfer-orders/candidates',
      query: { cashAccountId },
    });
  }

  /** Ghi nhận một lần xuất. Phản hồi không có tệp: tệp chỉ đi qua `file`. */
  export(id: string, ifMatch: string, key: string): Observable<TransferExportResultView> {
    return this.api.post<OperationData, { 201: TransferExportResultView }>(
      { url: '/api/transfer-orders/{id}/exports', path: { id } },
      { context: withIdempotencyKey(key), ifMatch },
    );
  }

  file(id: string, exportId: string): Observable<DownloadedFile> {
    return this.api.download({
      url: '/api/transfer-orders/{id}/exports/{exportId}/file',
      path: { id, exportId },
    });
  }
}
