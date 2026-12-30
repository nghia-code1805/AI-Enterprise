import { inject, Injectable, signal } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type { PickLineView, PickSuggestionView, StockMoveSourceDraftView } from '@api/generated';
import { SessionStore } from '@core/session';
import { formatQuantity, formatViDate } from '@shared/format';
import type { MepOption } from '@ui';
import { catchError, map, Observable, of, shareReplay, tap } from 'rxjs';

/** Đủ lớn để lõi liệt kê mọi chỗ còn hàng của mặt hàng. */
const EVERYTHING = '999999999999';

/** Chỗ lấy hàng: ô và lô. Gộp thành một giá trị vì người lấy hàng chọn cả hai cùng lúc. */
export interface Place {
  locationId: string | null;
  lotNo: string | null;
}

/** `<id ô>|<số lô>`; id không bao giờ có `|` nên số lô có `|` vẫn đọc lại đúng. */
export const placeKey = ({ locationId, lotNo }: Place): string => `${locationId ?? ''}|${lotNo ?? ''}`;

export function parsePlace(key: string | null): Place {
  const split = key?.indexOf('|') ?? -1;
  if (key === null || split === -1) {
    return { locationId: null, lotNo: null };
  }
  return { locationId: key.slice(0, split) || null, lotNo: key.slice(split + 1) || null };
}

/**
 * Các chỗ còn hàng của từng mặt hàng ở một kho, theo thứ tự nên lấy (hạn gần nhất trước, rồi lô nhập trước). Lõi đã bỏ lô hết hạn và
 * trừ phần phiếu khác đang chờ xác nhận. Cấp ở component của form.
 */
@Injectable()
export class PickSpots {
  private readonly api = inject(ApiClient);
  /** Không có quyền xem tồn thì không gợi ý được; lõi vẫn kiểm lúc lưu. */
  readonly allowed = inject(SessionStore).can('inventory.stock-balance:read');
  private readonly known = signal<ReadonlyMap<string, readonly PickLineView[]>>(new Map());
  private readonly asked = new Map<string, Observable<readonly PickLineView[]>>();

  /** `undefined` khi chưa tải xong. Đọc tín hiệu nên chỗ dùng tự cập nhật. */
  of(warehouseId: string | null, itemId: string | null): readonly PickLineView[] | undefined {
    return this.known().get(`${warehouseId ?? ''}/${itemId ?? ''}`);
  }

  /** Tải một lần cho mỗi mặt hàng ở mỗi kho; lỗi thì coi như không có gợi ý và lần sau hỏi lại. */
  load(warehouseId: string | null, itemId: string | null): Observable<readonly PickLineView[]> {
    if (!this.allowed || warehouseId === null || itemId === null) {
      return of([]);
    }
    const key = `${warehouseId}/${itemId}`;
    let asked = this.asked.get(key);
    if (asked === undefined) {
      asked = this.fetch({ warehouseId, itemId, quantity: EVERYTHING }).pipe(
        map(({ lines }) => lines),
        tap((lines) => this.known.update((all) => new Map(all).set(key, lines))),
        catchError(() => {
          this.asked.delete(key);
          return of([]);
        }),
        shareReplay(1),
      );
      this.asked.set(key, asked);
    }
    return asked;
  }

  /** Chỗ nên lấy cho cả phần còn lại của một chứng từ nguồn. */
  forSource({ sourceDocType, sourceDocId, moveType }: StockMoveSourceDraftView): Observable<PickSuggestionView> {
    return this.fetch({ sourceDocType, sourceDocId, moveType });
  }

  private fetch(query: object): Observable<PickSuggestionView> {
    return this.api.get<OperationData, { 200: PickSuggestionView }>({ url: '/api/pick-suggestions', query });
  }
}

export function spotOption(spot: PickLineView): MepOption {
  const parts = [
    ...(spot.lotNo === null ? [] : [`Lô ${spot.lotNo}`]),
    spot.locationCode ?? 'Chưa xếp ô',
    `còn ${formatQuantity(spot.quantity)}`,
    ...(spot.expiryDate === null ? [] : [`HSD ${formatViDate(spot.expiryDate)}`]),
  ];
  return { value: placeKey(spot), label: parts.join(' · ') };
}
