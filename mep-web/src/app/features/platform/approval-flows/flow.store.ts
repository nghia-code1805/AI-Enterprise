import { DestroyRef, inject, Injectable, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ApiClient, OperationData } from '@api/api-client';
import type {
  ApprovalFlowType,
  CreateFlowRequest,
  FlowSummary,
  FlowTypeWarnings,
  FlowView,
  PageResultFlowSummary,
  UpdateFlowRequest,
} from '@api/generated';
import type { ApiError } from '@core/errors';
import { withIdempotencyKey } from '@core/http';
import { everyPage, toStoreError, withRecord } from '@core/state';
import { signalStore } from '@ngrx/signals';
import { forkJoin, Subject, switchMap, map, catchError, of, throwError } from 'rxjs';

export const FlowStore = signalStore(
  withRecord<FlowView, UpdateFlowRequest, never, CreateFlowRequest>(() => {
    const api = inject(ApiClient);
    return {
      load: (id) =>
        api.getWithETag<OperationData, { 200: FlowView }>({ url: '/api/approval-flows/{id}', path: { id } }),
      create: (body, key) =>
        api.postWithETag<OperationData, { 201: FlowView }>(
          { url: '/api/approval-flows', body },
          { context: withIdempotencyKey(key) },
        ),
      save: (id, body, ifMatch) =>
        api.putWithETag<OperationData, { 200: FlowView }>(
          { url: '/api/approval-flows/{id}', path: { id }, body },
          { ifMatch },
        ),
      transition: () => throwError(() => new Error('Luồng duyệt không có bước chuyển trạng thái.')),
    };
  }),
);

/** Toàn cảnh cấu hình duyệt: mọi loại chứng từ, mọi luồng và các cảnh báo của lõi. */
export interface FlowOverview {
  types: readonly ApprovalFlowType[];
  flows: readonly FlowSummary[];
  warnings: readonly FlowTypeWarnings[];
}

/** Một cảnh báo chỉ hiểu được khi nhìn mọi luồng của cùng loại, nên hai trang luồng duyệt đều tải cả ba phần. Cấp ở component. */
@Injectable()
export class FlowCatalog {
  private readonly api = inject(ApiClient);
  private readonly requests = new Subject<void>();

  /** `null` là chưa tải xong lần nào. */
  readonly overview = signal<FlowOverview | null>(null);
  readonly error = signal<ApiError | null>(null);

  constructor() {
    this.requests
      .pipe(
        switchMap(() =>
          forkJoin({
            types: this.api.get<OperationData, { 200: ApprovalFlowType[] }>({ url: '/api/approval-flows/types' }),
            warnings: this.api.get<OperationData, { 200: FlowTypeWarnings[] }>({ url: '/api/approval-flows/coverage' }),
            flows: everyPage<FlowSummary>((page) =>
              this.api.get<OperationData, { 200: PageResultFlowSummary }>({ url: '/api/approval-flows', query: page }),
            ).pipe(map(({ rows }) => rows)),
          }).pipe(
            map((overview) => ({ overview, failure: null })),
            catchError((failure: unknown) => of({ overview: null, failure: toStoreError(failure) })),
          ),
        ),
        takeUntilDestroyed(inject(DestroyRef)),
      )
      .subscribe(({ overview, failure }) => {
        this.error.set(failure);
        if (overview !== null) {
          this.overview.set(overview);
        }
      });
  }

  load(): void {
    this.requests.next();
  }
}
