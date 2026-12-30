import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type { PageResultStockMoveSummaryView, StockMoveSummaryView, StockWorkView } from '@api/generated';
import type { ApiError } from '@core/errors';
import { toStoreError } from '@core/state';
import { UpdatesService } from '@core/updates';
import { patchState, signalStore, withMethods, withState } from '@ngrx/signals';
import { rxMethod } from '@ngrx/signals/rxjs-interop';
import { lastYear } from '@shared/dates';
import { catchError, debounceTime, EMPTY, forkJoin, pipe, Subject, switchMap, tap } from 'rxjs';

/** Số phiếu chờ xác nhận hiện một lần; nhiều hơn thì mở danh sách phiếu kho. */
const WAITING = 100;
/** Phiếu kho, đơn bán, đơn mua, hàng trả đổi thì việc của kho đổi theo. */
const TOPICS = ['inv.stock_move', 'sal.sales_order', 'pur.purchase_order', 'sal.sales_return'];
const RELOAD_AFTER_MS = 300;

interface WorkState {
  waiting: readonly StockMoveSummaryView[];
  /** Tổng số phiếu chờ xác nhận, kể cả phần chưa hiện. */
  waitingTotal: number;
  work: StockWorkView | null;
  loading: boolean;
  error: ApiError | null;
}

/** Việc của kho: phiếu chờ xác nhận, và chứng từ còn chờ nhập, chờ giao ở các kho người dùng được làm. */
export const WorkStore = signalStore(
  withState<WorkState>({ waiting: [], waitingTotal: 0, work: null, loading: false, error: null }),
  withMethods((store, api = inject(ApiClient)) => ({
    /** Tải lại, có thể chỉ một kho. Lỗi thì giữ danh sách cũ và chỉ đặt `error`. */
    load: rxMethod<string | null>(
      pipe(
        switchMap((warehouseId) => {
          patchState(store, { loading: true });
          const warehouse = warehouseId === null ? {} : { warehouseId };
          return forkJoin([
            api.get<OperationData, { 200: PageResultStockMoveSummaryView }>({
              url: '/api/stock-moves',
              query: {
                ...lastYear(),
                ...warehouse,
                status: 'PENDING_APPROVAL',
                sort: 'docDate,asc',
                page: 0,
                size: WAITING,
              },
            }),
            api.get<OperationData, { 200: StockWorkView }>({ url: '/api/stock-work', query: warehouse }),
          ]).pipe(
            tap(([moves, work]) =>
              patchState(store, {
                waiting: moves.items,
                waitingTotal: moves.totalItems,
                work,
                loading: false,
                error: null,
              }),
            ),
            catchError((error: unknown) => {
              patchState(store, { loading: false, error: toStoreError(error) });
              return EMPTY;
            }),
          );
        }),
      ),
    ),
  })),
  withMethods((_store, updates = inject(UpdatesService)) => ({
    /** Gọi `reload` khi có thay đổi liên quan; nhiều thay đổi liền nhau gộp một lần. Trả hàm hủy. */
    follow(reload: () => void): () => void {
      const changes = new Subject<void>();
      const subscription = changes.pipe(debounceTime(RELOAD_AFTER_MS)).subscribe(reload);
      const stops = TOPICS.map((topic) =>
        updates.watch(topic, { changed: () => changes.next(), reset: () => changes.next() }),
      );
      return () => {
        subscription.unsubscribe();
        stops.forEach((stop) => stop());
      };
    },
  })),
);
