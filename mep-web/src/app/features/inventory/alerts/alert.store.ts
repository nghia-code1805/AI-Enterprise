import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type { ExpiringLot, LowStockItem, PageResultExpiringLot, PageResultLowStockItem } from '@api/generated';
import { isUuid } from '@core/documents';
import { ListUrlConfig, toListParams, withPagedList } from '@core/state';
import { signalStore } from '@ngrx/signals';
import { MOVE_TOPIC } from '../moves/move.store';

export interface AlertFilter {
  warehouseId?: string;
}

const url: ListUrlConfig<AlertFilter> = {
  filterKeys: ['warehouseId'],
  readFilter: ({ warehouseId }) => (isUuid(warehouseId) ? { warehouseId } : {}),
};

/** Mặt hàng còn dùng được ít hơn mức tối thiểu đã khai của kho. Tính lúc xem. */
export const LowStockStore = signalStore(
  withPagedList<LowStockItem, AlertFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: MOVE_TOPIC,
      defaultSize: 50,
      url,
      load: (query) =>
        api.get<OperationData, { 200: PageResultLowStockItem }>({
          url: '/api/low-stock-items',
          query: toListParams(query),
        }),
    };
  }),
);

/** Lô còn tồn mà đã hoặc sắp hết hạn dùng. */
export const ExpiringLotStore = signalStore(
  withPagedList<ExpiringLot, AlertFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: MOVE_TOPIC,
      defaultSize: 50,
      url,
      load: (query) =>
        api.get<OperationData, { 200: PageResultExpiringLot }>({
          url: '/api/expiring-lots',
          query: toListParams(query),
        }),
    };
  }),
);
