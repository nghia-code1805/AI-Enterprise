import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  ItemWarehouseSettingView,
  ItemWarehouseSettingWriteRequest,
  PageResultItemWarehouseSettingView,
} from '@api/generated';
import { isUuid } from '@core/documents';
import { toListParams, toStoreError, withPagedList, withRecord } from '@core/state';
import { signalStore } from '@ngrx/signals';
import { catchError, map, of, throwError } from 'rxjs';

const TOPIC = 'inv.item_warehouse_setting';

export interface ItemSettingFilter {
  q?: string;
  warehouseId?: string;
}

/** Các mặt hàng đã khai ô cố định, tồn tối thiểu hoặc số ngày báo trước ở từng kho. */
export const ItemSettingListStore = signalStore(
  withPagedList<ItemWarehouseSettingView, ItemSettingFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: TOPIC,
      defaultSort: 'updatedAt,desc',
      url: {
        filterKeys: ['q', 'warehouseId'],
        readFilter: ({ q, warehouseId }) => ({
          ...(q === undefined ? {} : { q }),
          ...(isUuid(warehouseId) ? { warehouseId } : {}),
        }),
      },
      load: (query) =>
        api.get<OperationData, { 200: PageResultItemWarehouseSettingView }>({
          url: '/api/item-warehouse-settings',
          query: toListParams(query),
        }),
    };
  }),
);

/** Bản ghi của một mặt hàng ở một kho; `id` là `<kho>/<mặt hàng>` như trên đường dẫn. */
export interface ItemSetting extends ItemWarehouseSettingView {
  id: string;
}

/** Lõi đòi `If-Match: "0"` cho lần khai đầu tiên. */
const NEVER_SET = '"0"';

export const settingId = (warehouseId: string, itemId: string): string => `${warehouseId}/${itemId}`;

export const ItemSettingStore = signalStore(
  withRecord<ItemSetting, ItemWarehouseSettingWriteRequest, never>(() => {
    const api = inject(ApiClient);
    const target = (id: string) => {
      const [warehouseId = '', itemId = ''] = id.split('/');
      return { url: '/api/item-warehouse-settings/{warehouseId}/{itemId}', path: { warehouseId, itemId } } as const;
    };
    const record = ({ body, etag }: { body: ItemWarehouseSettingView; etag: string }) => ({
      body: { ...body, id: settingId(body.warehouseId, body.itemId) },
      etag,
    });
    return {
      // Chưa khai là chuyện thường: mở form trống thay vì báo không tìm thấy.
      load: (id) =>
        api.getWithETag<OperationData, { 200: ItemWarehouseSettingView }>(target(id)).pipe(
          map(record),
          catchError((failure: unknown) =>
            toStoreError(failure).code === 'MEP-API-NOT-FOUND'
              ? of({
                  body: {
                    ...target(id).path,
                    id,
                    fixedLocationId: null,
                    minQuantity: null,
                    expiryWarningDays: null,
                  },
                  etag: NEVER_SET,
                })
              : throwError(() => failure),
          ),
        ),
      save: (id, body, ifMatch) =>
        api
          .putWithETag<OperationData, { 200: ItemWarehouseSettingView }>({ ...target(id), body }, { ifMatch })
          .pipe(map(record)),
      transition: () => throwError(() => new Error('Cấu hình không có bước chuyển trạng thái.')),
    };
  }),
);
