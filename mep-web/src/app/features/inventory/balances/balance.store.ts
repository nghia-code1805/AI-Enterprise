import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  PageResultStockBalanceView,
  PageResultStockLocationBalanceView,
  StockBalanceView,
  StockLocationBalanceView,
} from '@api/generated';
import { isUuid } from '@core/documents';
import { ListUrlConfig, toListParams, withPagedList } from '@core/state';
import { signalStore } from '@ngrx/signals';
import { MOVE_TOPIC } from '../moves/move.store';

export interface BalanceFilter {
  q?: string;
  warehouseId?: string;
}

/** Xem theo ô và lô thì thu hẹp được tới một ô hoặc một lô vừa quét. */
export interface LocationBalanceFilter extends BalanceFilter {
  locationId?: string;
  lotId?: string;
}

const url: ListUrlConfig<BalanceFilter> = {
  filterKeys: ['q', 'warehouseId'],
  readFilter: ({ q, warehouseId }) => ({
    ...(q === undefined ? {} : { q }),
    ...(isUuid(warehouseId) ? { warehouseId } : {}),
  }),
};

const locationUrl: ListUrlConfig<LocationBalanceFilter> = {
  filterKeys: ['q', 'warehouseId', 'locationId', 'lotId'],
  readFilter: ({ locationId, lotId, ...common }) => ({
    ...url.readFilter(common),
    ...(isUuid(locationId) ? { locationId } : {}),
    ...(isUuid(lotId) ? { lotId } : {}),
  }),
};

/** Tồn của từng mặt hàng ở từng kho. */
export const WarehouseBalanceStore = signalStore(
  withPagedList<StockBalanceView, BalanceFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: MOVE_TOPIC,
      defaultSize: 50,
      url,
      load: (query) =>
        api.get<OperationData, { 200: PageResultStockBalanceView }>({
          url: '/api/stock-balances',
          query: toListParams(query),
        }),
    };
  }),
);

/** Tồn chia theo ô và lô. */
export const LocationBalanceStore = signalStore(
  withPagedList<StockLocationBalanceView, LocationBalanceFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: MOVE_TOPIC,
      defaultSize: 50,
      url: locationUrl,
      load: (query) =>
        api.get<OperationData, { 200: PageResultStockLocationBalanceView }>({
          url: '/api/stock-location-balances',
          query: toListParams(query),
        }),
    };
  }),
);
