import { ApiClient, OperationData } from '@api/api-client';
import type {
  PageResultPaymentSummaryView,
  PageResultReceiptSummaryView,
  PageResultStockMoveSummaryView,
} from '@api/generated';
import type { MepRelatedDocument } from '@ui';
import { map, Observable } from 'rxjs';

/** Lõi đòi khoảng ngày ở mọi danh sách chứng từ; tìm theo một chứng từ cụ thể thì ngày nào cũng lấy. */
export const ANY_DATE = { from: '2000-01-01', to: '2999-12-31' };
export const FIRST_PAGE = { page: 0, size: 200 };

/** Các chứng từ liên quan theo id, bỏ id trùng. */
export const relatedDocuments = (type: string, ids: readonly string[], canOpen: boolean): MepRelatedDocument[] =>
  [...new Set(ids)].map((id) => ({ type, id, canOpen }));

/** Phiếu nhập, phiếu xuất lập từ một chứng từ nguồn, cũ nhất trước. Cần `inventory.stock-move:read`. */
export const stockMovesOf = (api: ApiClient, sourceDocId: string): Observable<MepRelatedDocument[]> =>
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
    );

/** Phiếu chi đóng một chứng từ công nợ, cũ nhất trước. Cần `finance.payment:read`. */
export const paymentsOf = (api: ApiClient, settleDocId: string): Observable<MepRelatedDocument[]> =>
  api
    .get<OperationData, { 200: PageResultPaymentSummaryView }>({
      url: '/api/payments',
      query: { ...ANY_DATE, settleDocId, sort: 'docDate,asc', ...FIRST_PAGE },
    })
    .pipe(map(({ items }) => items.map(({ id, status }) => ({ type: 'PAYMENT', id, status, canOpen: true }))));

/** Phiếu thu đóng một chứng từ công nợ, cũ nhất trước. Cần `finance.receipt:read`. */
export const receiptsOf = (api: ApiClient, settleDocId: string): Observable<MepRelatedDocument[]> =>
  api
    .get<OperationData, { 200: PageResultReceiptSummaryView }>({
      url: '/api/receipts',
      query: { ...ANY_DATE, settleDocId, sort: 'docDate,asc', ...FIRST_PAGE },
    })
    .pipe(map(({ items }) => items.map(({ id, status }) => ({ type: 'RECEIPT', id, status, canOpen: true }))));
