import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type { PurchasingSettingView, SalesSettingView, SettingView } from '@api/generated';
import { withRecord } from '@core/state';
import { signalStore } from '@ngrx/signals';
import { map, throwError } from 'rxjs';

export type SettingKind = 'director-exception' | 'max-discount' | 'price-tolerance';

/** Một cài đặt; mỗi cài đặt có API và `ETag` riêng. */
export interface Setting {
  id: SettingKind;
  /** `true`/`false` với công tắc, phần trăm dạng chuỗi thập phân với hai cài đặt còn lại. */
  value: string;
}

const DIRECTOR_EXCEPTION = {
  url: '/api/tenant-settings/{key}',
  path: { key: 'separation.director-exception.enabled' },
} as const;

/** Lõi không trả `ETag` khi cài đặt còn ở mặc định; lần đặt đầu tiên không cần `If-Match`. */
const NEVER_SET = '';

export const SettingStore = signalStore(
  withRecord<Setting, string, never>(() => {
    const api = inject(ApiClient);
    const exception = ({ value, version }: SettingView): { body: Setting; etag: string } => ({
      body: { id: 'director-exception', value },
      etag: version === null ? NEVER_SET : `"${String(version)}"`,
    });
    const discount = ({ body, etag }: { body: SalesSettingView; etag: string }) => ({
      body: { id: 'max-discount' as const, value: body.maxDiscountPercent },
      etag,
    });
    const tolerance = ({ body, etag }: { body: PurchasingSettingView; etag: string }) => ({
      body: { id: 'price-tolerance' as const, value: body.priceTolerancePercent },
      etag,
    });
    return {
      load: (id) => {
        switch (id as SettingKind) {
          case 'director-exception':
            return api.get<OperationData, { 200: SettingView }>(DIRECTOR_EXCEPTION).pipe(map(exception));
          case 'max-discount':
            return api
              .getWithETag<OperationData, { 200: SalesSettingView }>({ url: '/api/sales-settings' })
              .pipe(map(discount));
          case 'price-tolerance':
            return api
              .getWithETag<OperationData, { 200: PurchasingSettingView }>({ url: '/api/purchasing-settings' })
              .pipe(map(tolerance));
        }
      },
      save: (id, value, ifMatch) => {
        switch (id as SettingKind) {
          case 'director-exception':
            return api
              .put<OperationData, { 200: SettingView }>(
                { ...DIRECTOR_EXCEPTION, body: { value } },
                ifMatch === NEVER_SET ? {} : { ifMatch },
              )
              .pipe(map(exception));
          case 'max-discount':
            return api
              .putWithETag<OperationData, { 200: SalesSettingView }>(
                { url: '/api/sales-settings', body: { maxDiscountPercent: value } },
                { ifMatch },
              )
              .pipe(map(discount));
          case 'price-tolerance':
            return api
              .putWithETag<OperationData, { 200: PurchasingSettingView }>(
                { url: '/api/purchasing-settings', body: { priceTolerancePercent: value } },
                { ifMatch },
              )
              .pipe(map(tolerance));
        }
      },
      transition: () => throwError(() => new Error('Cài đặt không có bước chuyển trạng thái.')),
    };
  }),
);
