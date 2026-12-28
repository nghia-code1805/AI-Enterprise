import { inject, Injectable } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  ItemBarcodeView,
  MasterStatus,
  PageResultItemBarcodeView,
  PageResultUomConversionView,
  UomConversionView,
} from '@api/generated';
import { withIdempotencyKey } from '@core/http';
import { AllRows, allRows } from '@core/state';
import { Observable, switchMap } from 'rxjs';

const CONVERSION = { url: '/api/items/{itemId}/uom-conversions/{id}' } as const;
const BARCODE = { url: '/api/items/{itemId}/barcodes/{id}' } as const;

/** Các dòng quy đổi đơn vị tính của một mặt hàng. Cấp ở component của thẻ, đặt `itemId` trước khi tải. */
@Injectable()
export class ItemConversions {
  private readonly api = inject(ApiClient);
  itemId = '';

  readonly rows: AllRows<UomConversionView> = allRows({
    topic: 'md.uom_conversion',
    load: (page) =>
      this.api.get<OperationData, { 200: PageResultUomConversionView }>({
        url: '/api/items/{itemId}/uom-conversions',
        path: { itemId: this.itemId },
        query: { ...page, sort: 'createdAt,asc' },
      }),
  });

  add(uomId: string, factor: string, key: string): Observable<UomConversionView> {
    return this.api.post<OperationData, { 201: UomConversionView }>(
      { url: '/api/items/{itemId}/uom-conversions', path: { itemId: this.itemId }, body: { uomId, factor } },
      { context: withIdempotencyKey(key) },
    );
  }

  setStatus(id: string, status: MasterStatus): Observable<UomConversionView> {
    const path = { itemId: this.itemId, id };
    return this.api
      .getWithETag<OperationData, { 200: UomConversionView }>({ ...CONVERSION, path })
      .pipe(
        switchMap(({ etag }) =>
          this.api.put<OperationData, { 200: UomConversionView }>(
            { ...CONVERSION, path, body: { status } },
            { ifMatch: etag },
          ),
        ),
      );
  }
}

/** Các mã vạch của một mặt hàng; dùng như `ItemConversions`. */
@Injectable()
export class ItemBarcodes {
  private readonly api = inject(ApiClient);
  itemId = '';

  readonly rows: AllRows<ItemBarcodeView> = allRows({
    topic: 'md.item_barcode',
    load: (page) =>
      this.api.get<OperationData, { 200: PageResultItemBarcodeView }>({
        url: '/api/items/{itemId}/barcodes',
        path: { itemId: this.itemId },
        query: { ...page, sort: 'createdAt,asc' },
      }),
  });

  add(code: string, uomId: string, key: string): Observable<ItemBarcodeView> {
    return this.api.post<OperationData, { 201: ItemBarcodeView }>(
      { url: '/api/items/{itemId}/barcodes', path: { itemId: this.itemId }, body: { code, uomId } },
      { context: withIdempotencyKey(key) },
    );
  }

  setStatus(id: string, status: MasterStatus): Observable<ItemBarcodeView> {
    const path = { itemId: this.itemId, id };
    return this.api
      .getWithETag<OperationData, { 200: ItemBarcodeView }>({ ...BARCODE, path })
      .pipe(
        switchMap(({ etag }) =>
          this.api.put<OperationData, { 200: ItemBarcodeView }>(
            { ...BARCODE, path, body: { status } },
            { ifMatch: etag },
          ),
        ),
      );
  }
}
