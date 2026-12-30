import { inject, Injectable, signal, WritableSignal } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  PageResultStockLocationBalanceView,
  PutAwayReason,
  PutAwaySuggestionView,
  StockLocationBalanceView,
} from '@api/generated';
import { FIRST_PAGE } from '@core/documents';
import { catchError, map, Observable, of, shareReplay, tap } from 'rxjs';

const REASON: Readonly<Record<PutAwayReason, string>> = {
  FIXED: 'ô cố định của mặt hàng',
  SAME_LOT: 'đang có cùng lô',
  SAME_ITEM: 'đang có cùng mặt hàng',
  EMPTY: 'ô đang trống',
};

/**
 * Chỗ đang để của từng mặt hàng ở một kho, và ô nên cất. Khác `PickSpots` của phiếu xuất: có cả lô đã hết hạn (cần dời ra khu riêng) và
 * không trừ phần phiếu khác đang chờ. Cấp ở component của form.
 */
@Injectable()
export class BinPlaces {
  private readonly api = inject(ApiClient);
  private readonly places = signal<ReadonlyMap<string, readonly StockLocationBalanceView[]>>(new Map());
  private readonly bins = signal<ReadonlyMap<string, readonly PutAwaySuggestionView[]>>(new Map());
  private readonly asked = new Map<string, Observable<unknown>>();

  /** `undefined` khi chưa tải xong. */
  placesOf(warehouseId: string | null, itemId: string | null): readonly StockLocationBalanceView[] | undefined {
    return this.places().get(`${warehouseId ?? ''}/${itemId ?? ''}`);
  }

  loadPlaces(warehouseId: string, itemId: string): Observable<readonly StockLocationBalanceView[]> {
    return this.once(`${warehouseId}/${itemId}`, this.places, () =>
      this.api
        .get<OperationData, { 200: PageResultStockLocationBalanceView }>({
          url: '/api/stock-location-balances',
          query: { warehouseId, itemId, ...FIRST_PAGE },
        })
        .pipe(map(({ items }) => items)),
    );
  }

  loadBins(warehouseId: string, itemId: string, lotNo: string | null): Observable<readonly PutAwaySuggestionView[]> {
    return this.once(`${warehouseId}/${itemId}/${lotNo ?? ''}`, this.bins, () =>
      this.api.get<OperationData, { 200: PutAwaySuggestionView[] }>({
        url: '/api/put-away-suggestions',
        query: { warehouseId, itemId, ...(lotNo === null ? {} : { lotNo }) },
      }),
    );
  }

  /** "Nên cất vào A-02 (đang có cùng lô)"; bỏ ô hàng đang nằm. */
  suggestion(warehouseId: string | null, itemId: string, lotNo: string | null, from: string | null): string | null {
    const best = this.bins()
      .get(`${warehouseId ?? ''}/${itemId}/${lotNo ?? ''}`)
      ?.find(({ locationId }) => locationId !== from);
    return best === undefined ? null : `Nên cất vào ${best.locationCode} (${REASON[best.reason]}).`;
  }

  /** Hỏi một lần cho mỗi khóa; lỗi thì coi như không có và lần sau hỏi lại. */
  private once<T>(
    key: string,
    known: WritableSignal<ReadonlyMap<string, readonly T[]>>,
    fetch: () => Observable<readonly T[]>,
  ): Observable<readonly T[]> {
    let asked = this.asked.get(key) as Observable<readonly T[]> | undefined;
    if (asked === undefined) {
      asked = fetch().pipe(
        tap((found) => known.update((all) => new Map(all).set(key, found))),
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
}
