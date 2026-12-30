import { inject } from '@angular/core';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  DocumentHistoryEntry,
  DocumentStatus,
  MoveType,
  PageResultStockMoveSummaryView,
  StockMoveCreateRequest,
  StockMoveDetailView,
  StockMoveFromSourceRequest,
  StockMoveLotCheckView,
  StockMoveSourceDraftView,
  StockMoveSummaryView,
  StockMoveUpdateRequest,
} from '@api/generated';
import { withIdempotencyKey } from '@core/http';
import { toListParams, withDocument, withPagedList } from '@core/state';
import { signalStore, withMethods } from '@ngrx/signals';
import { isIsoDate, recentRange } from '@shared/dates';
import { isDocumentStatus } from '@shared/document';
import { map, Observable } from 'rxjs';
import { isMoveType } from './move-types';

export const MOVE_TOPIC = 'inv.stock_move';
const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;
export const isUuid = (value: string | undefined): value is string => value !== undefined && UUID.test(value);

export interface MoveFilter {
  from: string;
  to: string;
  q?: string;
  status?: DocumentStatus;
  moveType?: MoveType;
  warehouseId?: string;
}

/** Danh sách phiếu kho; bộ lọc, trang và thứ tự nằm trên địa chỉ trang. */
export const MoveListStore = signalStore(
  withPagedList<StockMoveSummaryView, MoveFilter>(() => {
    const api = inject(ApiClient);
    return {
      topic: MOVE_TOPIC,
      defaultSort: 'docDate,desc',
      url: {
        filterKeys: ['from', 'to', 'q', 'status', 'moveType', 'warehouseId'],
        sorts: ['docDate', 'docNo', 'createdAt'],
        readFilter: ({ from, to, q, status, moveType, warehouseId }) => {
          const range = recentRange();
          return {
            from: isIsoDate(from) ? from : range.from,
            to: isIsoDate(to) ? to : range.to,
            ...(q === undefined ? {} : { q }),
            ...(isDocumentStatus(status) ? { status } : {}),
            ...(isMoveType(moveType) ? { moveType } : {}),
            ...(isUuid(warehouseId) ? { warehouseId } : {}),
          };
        },
      },
      load: (query) =>
        api.get<OperationData, { 200: PageResultStockMoveSummaryView }>({
          url: '/api/stock-moves',
          query: toListParams(query),
        }),
    };
  }),
);

/** Lập tay (chuyển kho) hoặc lập từ một chứng từ nguồn. */
export type NewMove = { manual: StockMoveCreateRequest } | { source: StockMoveFromSourceRequest };

const TRANSITIONS = {
  submit: { url: '/api/stock-moves/{id}/submit' },
  approve: { url: '/api/stock-moves/{id}/approve' },
  returnToDraft: { url: '/api/stock-moves/{id}/return' },
  reverse: { url: '/api/stock-moves/{id}/reverse' },
} as const;

/** Một phiếu kho đang mở. Thao tác `reverse` trả về **phiếu đảo** vừa lập, không phải phiếu gốc: trang phải chuyển sang phiếu đó. */
export const MoveStore = signalStore(
  withDocument<StockMoveDetailView, StockMoveUpdateRequest, NewMove, 'reverse'>(() => {
    const api = inject(ApiClient);
    return {
      topic: MOVE_TOPIC,
      load: (id) =>
        api.getWithETag<OperationData, { 200: StockMoveDetailView }>({ url: '/api/stock-moves/{id}', path: { id } }),
      create: (move, key) =>
        api.postWithETag<OperationData, { 201: StockMoveDetailView }>(
          'manual' in move
            ? { url: '/api/stock-moves', body: move.manual }
            : { url: '/api/stock-moves/from-source', body: move.source },
          { context: withIdempotencyKey(key) },
        ),
      save: (id, body, ifMatch) =>
        api.putWithETag<OperationData, { 200: StockMoveDetailView }>(
          { url: '/api/stock-moves/{id}', path: { id }, body },
          { ifMatch },
        ),
      remove: (id, ifMatch) =>
        api
          .delete<OperationData, { 204: void }>({ url: '/api/stock-moves/{id}', path: { id } }, { ifMatch })
          .pipe(map(() => true)),
      transition: (id, action, ifMatch, key, { comment, exceptionReason }) => {
        const context = withIdempotencyKey(key);
        const body =
          action === 'approve'
            ? { comment, exceptionReason }
            : action === 'reverse'
              ? { docDate: null, note: comment }
              : { comment };
        return api.postWithETag<OperationData, { 200: StockMoveDetailView }>(
          { ...TRANSITIONS[action], path: { id }, body },
          // Trình và lập phiếu đảo không nhận If-Match.
          { context, ...(ifMatch === null || action === 'submit' || action === 'reverse' ? {} : { ifMatch }) },
        );
      },
    };
  }),
  withMethods((_store, api = inject(ApiClient)) => ({
    history: (id: string): Observable<DocumentHistoryEntry[]> =>
      api.get<OperationData, { 200: DocumentHistoryEntry[] }>({
        url: '/api/stock-moves/{id}/history',
        path: { id },
      }),
    lotChecks: (id: string): Observable<StockMoveLotCheckView[]> =>
      api.get<OperationData, { 200: StockMoveLotCheckView[] }>({
        url: '/api/stock-moves/{id}/lot-checks',
        path: { id },
      }),
    /** Phần còn lại của chứng từ nguồn, và các phiếu của nó đang làm dở. */
    sourceDraft: (
      sourceDocType: string,
      sourceDocId: string,
      moveType: MoveType | null,
    ): Observable<StockMoveSourceDraftView> =>
      api.get<OperationData, { 200: StockMoveSourceDraftView }>({
        url: '/api/stock-moves/source-draft',
        query: { sourceDocType, sourceDocId, ...(moveType === null ? {} : { moveType }) },
      }),
  })),
);
