import { ApiClient, DownloadedFile, OperationData } from '@api/api-client';
import type { Observable } from 'rxjs';

/** Địa chỉ viết đủ chữ để `check:api` đối chiếu được với `openapi.json`. */
const PRINTABLE = {
  quotation: '/api/quotations/{id}/pdf',
  'purchase-order': '/api/purchase-orders/{id}/pdf',
  'stock-move': '/api/stock-moves/{id}/pdf',
  receipt: '/api/receipts/{id}/pdf',
  payment: '/api/payments/{id}/pdf',
} as const;

/** Bản in PDF của một chứng từ, lõi dựng lúc hỏi (ADR 0075). `form` chỉ có ở phiếu kho: phiếu kho hay biên bản giao hàng. */
export const printout = (
  api: ApiClient,
  kind: keyof typeof PRINTABLE,
  id: string,
  form?: 'VOUCHER' | 'DELIVERY_NOTE',
): Observable<DownloadedFile> =>
  api.download<OperationData>({
    url: PRINTABLE[kind],
    path: { id },
    ...(form === undefined ? {} : { query: { form } }),
  });
