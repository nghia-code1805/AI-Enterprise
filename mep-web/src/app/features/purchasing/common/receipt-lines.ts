import type { ApiClient, OperationData } from '@api/api-client';
import type { GoodsReceiptLineView, PageResultGoodsReceiptLineView, ReceiptLineState } from '@api/generated';
import { FIRST_PAGE } from '@core/documents';
import { map, Observable } from 'rxjs';

/** Lấy các lần nhận theo nhà cung cấp (trống `state` là còn hàng chưa lên hóa đơn), hoặc mọi lần nhận của một đơn mua. */
export type ReceiptLinesOf = { supplierId: string; state?: ReceiptLineState } | { purchaseOrderId: string };

/**
 * Các dòng nhận hàng còn hiệu lực, nhận trước đứng trước, tối đa 200 (bằng số dòng nhiều nhất của một hóa đơn). Cần
 * `purchasing.supplier-invoice:read`.
 */
export const receiptLines = (
  api: ApiClient,
  of: ReceiptLinesOf,
): Observable<{ lines: GoodsReceiptLineView[]; total: number }> =>
  api
    .get<OperationData, { 200: PageResultGoodsReceiptLineView }>({
      url: '/api/receipt-lines',
      query: { ...of, ...FIRST_PAGE },
    })
    .pipe(map(({ items, totalItems }) => ({ lines: items, total: totalItems })));
