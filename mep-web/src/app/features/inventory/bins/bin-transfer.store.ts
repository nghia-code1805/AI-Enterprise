import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type { BinTransferCreateRequest, BinTransferView, PageResultBinTransferView } from '@api/generated';
import { isUuid } from '@core/documents';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withPagedList } from '@core/state';
import { signalStore, withMethods } from '@ngrx/signals';
import type { Observable } from 'rxjs';

export interface BinTransferFilter {
  warehouseId?: string;
  itemId?: string;
}

/** Các lần chuyển ô, mới nhất trước. Không sửa, không xóa: chuyển nhầm thì chuyển ngược lại. */
export const BinTransferStore = signalStore(
  withPagedList<BinTransferView, BinTransferFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: 'inv.bin_transfer',
      defaultSort: 'createdAt,desc',
      url: {
        filterKeys: ['warehouseId', 'itemId'],
        sorts: ['createdAt'],
        readFilter: ({ warehouseId, itemId }) => ({
          ...(isUuid(warehouseId) ? { warehouseId } : {}),
          ...(isUuid(itemId) ? { itemId } : {}),
        }),
      },
      load: (query) =>
        api.get<OperationData, { 200: PageResultBinTransferView }>({
          url: '/api/bin-transfers',
          query: toListParams(query),
        }),
    };
  }),
  withMethods((_store, api = inject(ApiClient)) => ({
    transfer: (body: BinTransferCreateRequest, key: string): Observable<BinTransferView[]> =>
      api.post<OperationData, { 201: BinTransferView[] }>(
        { url: '/api/bin-transfers', body },
        { context: withIdempotencyKey(key) },
      ),
  })),
);
