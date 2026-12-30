import { DestroyRef, inject, signal, Signal } from '@angular/core';
import { takeUntilDestroyed, toObservable } from '@angular/core/rxjs-interop';
import { catchError, combineLatest, debounceTime, Observable, of, startWith, Subject, switchMap, tap } from 'rxjs';
import { UpdatesService } from '../updates/updates.service';

/** Nhiều thay đổi liền nhau của change feed chỉ tải lại một lần. */
const RELOAD_AFTER_MS = 300;

export interface RelatedData<R> {
  data: Signal<R>;
  /** Lần tải gần nhất lỗi: `data` là bản cũ, trang mời thử lại. */
  failed: Signal<boolean>;
  reload(): void;
}

/**
 * Dữ liệu đi kèm bản ghi đang mở nhưng thuộc loại khác (các lần nhận hàng của đơn mua, chứng từ liên quan): tải lại khi bản ghi đổi và khi một
 * trong `topics` có thay đổi. Gọi ở constructor hoặc khởi tạo thuộc tính của component. Mở bản ghi khác thì về `empty` trước khi tải.
 */
export function relatedData<T extends { id: string }, R>(
  record: Signal<T | null>,
  topics: readonly string[],
  empty: R,
  load: (record: T) => Observable<R>,
): RelatedData<R> {
  const updates = inject(UpdatesService);
  const data = signal(empty);
  const failed = signal(false);
  const again = new Subject<void>();
  const changes = new Subject<void>();
  const stops = topics.map((topic) =>
    updates.watch(topic, { changed: () => changes.next(), reset: () => changes.next() }),
  );
  inject(DestroyRef).onDestroy(() => stops.forEach((stop) => stop()));
  let shown: string | null = null;

  combineLatest([
    toObservable(record),
    changes.pipe(debounceTime(RELOAD_AFTER_MS), startWith(undefined)),
    again.pipe(startWith(undefined)),
  ])
    .pipe(
      tap(([current]) => {
        if ((current?.id ?? null) !== shown) {
          shown = current?.id ?? null;
          data.set(empty);
        }
        failed.set(false);
      }),
      switchMap(([current]) =>
        current === null
          ? of(null)
          : load(current).pipe(
              tap((result) => data.set(result)),
              catchError(() => {
                failed.set(true);
                return of(null);
              }),
            ),
      ),
      takeUntilDestroyed(),
    )
    .subscribe();
  return { data: data.asReadonly(), failed: failed.asReadonly(), reload: () => again.next() };
}
