import { DestroyRef, inject, Signal, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { catchError, EMPTY, expand, map, Observable, of, reduce, Subject, switchMap, tap } from 'rxjs';
import type { ApiError } from '../errors/api-error';
import { UpdatesService } from '../updates/updates.service';
import { MAX_PAGE_SIZE, PageResult } from './paging';
import { toStoreError } from './store-error';
import { PAGED_LIST_RELOAD_DEBOUNCE_MS } from './with-paged-list';

/** Tải tối đa chừng này dòng: đủ cho cây tổ chức và kho lớn, mà trình duyệt vẫn vẽ được. */
const MAX_ROWS = 2_000;

export interface AllRowsConfig<T> {
  /** Chủ đề change feed: có thay đổi thì tải lại. */
  topic: string;
  /** Một trang của danh sách; thứ tự phải cố định giữa các trang. */
  load(page: { page: number; size: number }): Observable<PageResult<T>>;
}

export interface AllRows<T> {
  readonly items: Signal<readonly T[]>;
  /** Tổng số dòng ở lõi; lớn hơn `items().length` là đã cắt ở giới hạn. */
  readonly total: Signal<number>;
  readonly loading: Signal<boolean>;
  /** Lỗi của lần tải gần nhất; các dòng của lần trước ở lại. */
  readonly error: Signal<ApiError | null>;
  /** Tải (lại) từ đầu; lần đang chạy bị bỏ. */
  load(): void;
}

/** Mọi dòng của một danh sách, qua nhiều trang liên tiếp, tối đa `MAX_ROWS`. */
export function everyPage<T>(load: AllRowsConfig<T>['load']): Observable<{ rows: T[]; count: number }> {
  return load({ page: 0, size: MAX_PAGE_SIZE }).pipe(
    expand((page, index) =>
      page.items.length > 0 && (index + 1) * MAX_PAGE_SIZE < Math.min(page.totalItems, MAX_ROWS)
        ? load({ page: index + 1, size: MAX_PAGE_SIZE })
        : EMPTY,
    ),
    reduce<PageResult<T>, { rows: T[]; count: number }>(
      (all, page) => ({ rows: [...all.rows, ...page.items], count: page.totalItems }),
      { rows: [], count: 0 },
    ),
  );
}

/**
 * Tải **cả** danh sách bằng nhiều trang liên tiếp, cho màn hình phải có đủ dòng mới vẽ được (cây). Danh sách thường thì dùng
 * `withPagedList`. Gọi trong ngữ cảnh inject của component hoặc service của màn hình.
 */
export function allRows<T>(config: AllRowsConfig<T>): AllRows<T> {
  const items = signal<readonly T[]>([]);
  const total = signal(0);
  const loading = signal(false);
  const error = signal<ApiError | null>(null);
  const requests = new Subject<void>();
  let started = false;
  let timer: ReturnType<typeof setTimeout> | undefined;

  const load = (): void => {
    started = true;
    requests.next();
  };

  requests
    .pipe(
      tap(() => loading.set(true)),
      switchMap(() =>
        everyPage((page) => config.load(page)).pipe(
          map((all) => ({ all, failure: null })),
          catchError((failure: unknown) => of({ all: null, failure: toStoreError(failure) })),
        ),
      ),
      takeUntilDestroyed(),
    )
    .subscribe(({ all, failure }) => {
      loading.set(false);
      error.set(failure);
      if (all !== null) {
        items.set(all.rows);
        total.set(all.count);
      }
    });

  const schedule = (): void => {
    if (started) {
      clearTimeout(timer);
      timer = setTimeout(load, PAGED_LIST_RELOAD_DEBOUNCE_MS);
    }
  };
  const unwatch = inject(UpdatesService).watch(config.topic, { changed: schedule, reset: schedule });
  inject(DestroyRef).onDestroy(() => {
    clearTimeout(timer);
    unwatch();
  });

  return { items, total, loading, error, load };
}
