import { inject, Injectable } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  LocationCreateRequest,
  LocationUpdateRequest,
  LocationView,
  PageResultLocationView,
  PageResultWarehouseView,
  WarehouseCreateRequest,
  WarehouseUpdateRequest,
  WarehouseView,
} from '@api/generated';
import { withIdempotencyKey } from '@core/http';
import { AllRows, allRows, toListParams, withPagedList, withRecord } from '@core/state';
import { signalStore } from '@ngrx/signals';
import type { MasterFilter } from '../common/master-status';
import { MASTER_LIST_URL, noTransition } from '../common/master-stores';

const TOPIC = 'md.warehouse';
const LOCATION_TOPIC = 'md.location';

export const WarehouseListStore = signalStore(
  withPagedList<WarehouseView, MasterFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      defaultSort: 'code,asc',
      url: MASTER_LIST_URL,
      load: (query) =>
        api.get<OperationData, { 200: PageResultWarehouseView }>({
          url: '/api/warehouses',
          query: toListParams(query),
        }),
    };
  }),
);

export const WarehouseStore = signalStore(
  withRecord<WarehouseView, WarehouseUpdateRequest, never, WarehouseCreateRequest>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      load: (id) =>
        api.getWithETag<OperationData, { 200: WarehouseView }>({ url: '/api/warehouses/{id}', path: { id } }),
      create: (body, key) =>
        api.postWithETag<OperationData, { 201: WarehouseView }>(
          { url: '/api/warehouses', body },
          { context: withIdempotencyKey(key) },
        ),
      save: (id, body, ifMatch) =>
        api.putWithETag<OperationData, { 200: WarehouseView }>(
          { url: '/api/warehouses/{id}', path: { id }, body },
          { ifMatch },
        ),
      transition: noTransition,
    };
  }),
);

/** Vị trí của một kho: cả cây, và kết quả của bộ lọc đang đặt. Đặt `warehouseId` trước khi tải. */
@Injectable()
export class WarehouseLocations {
  private readonly api = inject(ApiClient);
  warehouseId = '';
  filter: MasterFilter = {};

  readonly all: AllRows<LocationView> = allRows({ topic: LOCATION_TOPIC, load: (page) => this.fetch(page, {}) });
  readonly found: AllRows<LocationView> = allRows({
    topic: LOCATION_TOPIC,
    load: (page) => this.fetch(page, this.filter),
  });

  private fetch(page: { page: number; size: number }, filter: MasterFilter) {
    return this.api.get<OperationData, { 200: PageResultLocationView }>({
      url: '/api/locations',
      query: { warehouseId: this.warehouseId, ...page, ...filter, sort: 'code,asc' },
    });
  }
}

export const LocationStore = signalStore(
  withRecord<LocationView, LocationUpdateRequest, never, LocationCreateRequest>(() => {
    const api = inject(ApiClient);
    return {
      topic: LOCATION_TOPIC,
      load: (id) => api.getWithETag<OperationData, { 200: LocationView }>({ url: '/api/locations/{id}', path: { id } }),
      create: (body, key) =>
        api.postWithETag<OperationData, { 201: LocationView }>(
          { url: '/api/locations', body },
          { context: withIdempotencyKey(key) },
        ),
      save: (id, body, ifMatch) =>
        api.putWithETag<OperationData, { 200: LocationView }>(
          { url: '/api/locations/{id}', path: { id }, body },
          { ifMatch },
        ),
      transition: noTransition,
    };
  }),
);
