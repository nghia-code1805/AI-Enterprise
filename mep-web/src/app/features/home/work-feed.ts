import { DestroyRef, inject, Injectable, Signal, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ApiClient, OperationData } from '@api/api-client';
import type { ApprovalInbox, MyDocumentState, PageResultMyDocument } from '@api/generated';
import { toStoreError } from '@core/state';
import { UpdatesService } from '@core/updates';
import { catchError, debounceTime, EMPTY, merge, Observable, Subject, switchMap, tap } from 'rxjs';

/** Thay đổi tới liền nhau thì tải lại một lần. */
const SETTLE_MS = 300;

/** Một danh sách trên trang chủ hoặc trang hàng chờ duyệt. */
export interface Feed<T> {
  /** `null` khi chưa tải xong lần nào. */
  data: Signal<T | null>;
  /** Câu lỗi của lần tải gần nhất; danh sách cũ vẫn giữ. */
  error: Signal<string | null>;
  reload(): void;
}

/** Nguồn việc: tải khi mở trang và tải lại ngầm khi change feed báo có gì đổi. Cấp ở component của trang. */
@Injectable()
export class WorkFeed {
  private readonly api = inject(ApiClient);
  private readonly destroyRef = inject(DestroyRef);
  private readonly changed = new Subject<void>();

  constructor() {
    this.destroyRef.onDestroy(inject(UpdatesService).watchAny(() => this.changed.next()));
  }

  inbox(limit: number): Feed<ApprovalInbox> {
    return this.feed(() =>
      this.api.get<OperationData, { 200: ApprovalInbox }>({ url: '/api/approvals/inbox', query: { limit } }),
    );
  }

  mine(state: MyDocumentState, size: () => number): Feed<PageResultMyDocument> {
    return this.feed(() =>
      this.api.get<OperationData, { 200: PageResultMyDocument }>({
        url: '/api/documents/mine',
        query: { state, page: 0, size: size() },
      }),
    );
  }

  private feed<T>(load: () => Observable<T>): Feed<T> {
    const data = signal<T | null>(null);
    const error = signal<string | null>(null);
    const asked = new Subject<void>();
    merge(asked, this.changed.pipe(debounceTime(SETTLE_MS)))
      .pipe(
        switchMap(() =>
          load().pipe(
            tap((result) => {
              data.set(result);
              error.set(null);
            }),
            catchError((failure: unknown) => {
              error.set(toStoreError(failure).detail);
              return EMPTY;
            }),
          ),
        ),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe();
    asked.next();
    return { data: data.asReadonly(), error: error.asReadonly(), reload: () => asked.next() };
  }
}
