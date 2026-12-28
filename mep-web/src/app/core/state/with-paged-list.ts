import { inject } from '@angular/core';
import { NavigationEnd, Router } from '@angular/router';
import {
  patchState,
  signalStoreFeature,
  withFeature,
  withHooks,
  withMethods,
  withProps,
  withState,
} from '@ngrx/signals';
import { rxMethod } from '@ngrx/signals/rxjs-interop';
import { catchError, defer, EMPTY, Observable, pipe, Subscription, switchMap, tap } from 'rxjs';
import type { ApiError } from '../errors/api-error';
import { UpdatesService } from '../updates/updates.service';
import { ListUrlConfig, readListQuery, writeListQuery } from './list-url';
import { assertPageAndSize, assertSort, DEFAULT_PAGE_SIZE, ListQuery, PageResult } from './paging';
import { toStoreError } from './store-error';

export type { ListUrlConfig } from './list-url';

/** Khoảng im lặng trước khi tải lại vì change feed: nhiều sự kiện liền nhau gộp thành một lần tải. */
export const PAGED_LIST_RELOAD_DEBOUNCE_MS = 300;

export interface PagedListConfig<T, F extends object> {
  /**
   * Tải một trang. Thường là `api.get(…, { query: toListParams(query) })`. Lỗi chảy về `error` của kho (đã đổi
   * thành `ApiError`); kho không hiện thông báo, màn hình danh sách hiển thị `error()` và nút gọi `reload()`.
   */
  load(query: ListQuery<F>): Observable<PageResult<T>>;
  /** Chủ đề của change feed (`GET /api/updates`); có thì kho tự tải lại khi chủ đề đổi hoặc `reset`. */
  topic?: string;
  /** Thứ tự ban đầu, dạng `<thuộc tính>[,asc|desc]`; không có thì chỉ theo `id` ở lõi. */
  defaultSort?: string;
  /** Kích thước trang ban đầu, 1–200; mặc định 20. */
  defaultSize?: number;
  /** Bộ lọc ban đầu; mặc định `{}` (vì vậy mọi trường của `F` nên là tùy chọn). */
  defaultFilter?: F;
  /**
   * Có thì bộ lọc, trang và thứ tự nằm trên địa chỉ trang: `load()` đầu tiên đọc từ đó, mỗi lần đổi thì ghi lại, và bấm Lùi, Tiến
   * hay bấm lại mục menu thì danh sách theo địa chỉ mới. Khi đó bộ lọc ban đầu là kết quả của `readFilter({})`.
   */
  url?: ListUrlConfig<F>;
}

export interface PagedListState<T, F extends object> {
  /** Các dòng của lần tải **thành công gần nhất**; lỗi không xóa chúng. */
  items: T[];
  /** Truy vấn hiện tại (trang, kích thước, thứ tự, bộ lọc): cái đã **yêu cầu**, kể cả khi lần tải đang bay hoặc lỗi. */
  page: number;
  size: number;
  sort: string | null;
  filter: F;
  /** Số liệu của lần tải thành công gần nhất. */
  totalItems: number;
  totalPages: number;
  loading: boolean;
  /** Lỗi của lần tải gần nhất (xóa khi bắt đầu lần tải sau). */
  error: ApiError | null;
}

/**
 * Tính năng SignalStore cho danh sách phân trang offset (ADR 0014): trang, kích thước, thứ tự, bộ lọc, tải một
 * trang, và tải lại theo change feed.
 *
 * - Request mới hủy request cũ (`switchMap`): phản hồi của truy vấn đã bị thay thế không bao giờ ghi đè state.
 * - Giá trị phân trang sai (`size` ngoài 1–200, `page` âm hay không nguyên, `sort` sai dạng) ném `RangeError` ngay
 *   ở nơi gọi, không gửi request: lõi trả 400 chứ không tự kẹp.
 * - `setPage`, `setSort`, `setFilter` đổi truy vấn rồi tải; `setSort` và `setFilter` về trang 0.
 * - Lỗi (kể cả của lần tải do change feed) chỉ vào `error`; kho không gọi `ErrorPresenter`, nên tải ngầm không bao
 *   giờ spam thông báo. Màn hình hiện `error()` và nút "Thử lại" gọi `reload()`.
 * - Có `topic`: đăng ký `UpdatesService.watch`; `changed`/`reset` tải lại **truy vấn hiện tại** sau 300 ms im lặng
 *   (chỉ khi đã tải ít nhất một lần). Hủy đăng ký và hẹn giờ khi kho bị hủy. Vì vậy hãy cấp kho ở mức route hoặc
 *   component, không `providedIn: 'root'`: kho gốc sống cả phiên và tải lại mãi cả khi màn hình đã đóng.
 * - Có `url`: truy vấn nằm trên địa chỉ trang (xem `PagedListConfig.url`). Ghi địa chỉ bằng `replaceUrl` nên gõ một từ vào ô tìm
 *   không sinh ra năm bước để bấm Lùi; mở chi tiết rồi bấm Lùi vẫn về đúng danh sách đang lọc.
 * - `setup` chạy trong ngữ cảnh inject, đúng một lần cho mỗi kho.
 * - State bị đóng băng ở chế độ dev của NgRx: sao chép trước khi sửa `items`.
 */
export function withPagedList<T, F extends object = Record<string, never>>(setup: () => PagedListConfig<T, F>) {
  return signalStoreFeature(
    withProps(() => {
      const list = resolveConfig<T, F>(setup());
      return { _list: list, _router: list.url === undefined ? null : inject(Router) };
    }),
    withFeature(({ _list }) =>
      withState<PagedListState<T, F>>({
        items: [],
        page: 0,
        size: _list.defaultSize,
        sort: _list.defaultSort,
        filter: _list.defaultFilter,
        totalItems: 0,
        totalPages: 0,
        loading: false,
        error: null,
      }),
    ),
    withState({ _started: false }),
    withMethods((store) => {
      const list = store._list;

      const run = rxMethod<ListQuery<F>>(
        pipe(
          switchMap((query) => {
            patchState(store, { loading: true, error: null });
            return defer(() => list.load(query)).pipe(
              tap((result) =>
                patchState(store, {
                  items: result.items,
                  totalItems: result.totalItems,
                  totalPages: result.totalPages,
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
      );

      const current = (): ListQuery<F> => ({
        page: store.page(),
        size: store.size(),
        sort: store.sort(),
        filter: store.filter(),
      });

      function execute(): void {
        patchState(store, { _started: true });
        run(current());
      }

      /** Ghi truy vấn hiện tại lên địa chỉ trang; giữ nguyên các tham số khác. */
      function writeUrl(): void {
        const router = store._router;
        const url = list.url;
        if (router !== null && url !== undefined) {
          const queryParams = writeListQuery(current(), url, { sort: list.defaultSort, size: list.defaultSize });
          void router.navigate([], { queryParams, queryParamsHandling: 'merge', replaceUrl: true });
        }
      }

      /** Lấy truy vấn từ địa chỉ trang vào state. Trả `true` khi có gì khác. */
      function readUrl(): boolean {
        const router = store._router;
        const url = list.url;
        if (router === null || url === undefined) {
          return false;
        }
        const defaults = { sort: list.defaultSort, size: list.defaultSize };
        const next = readListQuery(router.parseUrl(router.url).queryParams, url, defaults);
        // So ở dạng ghi trên địa chỉ: thứ tự khóa của hai bộ lọc không làm chúng thành khác nhau.
        const wanted = writeListQuery(next, url, defaults);
        const shown = writeListQuery(current(), url, defaults);
        if (Object.entries(wanted).every(([name, value]) => shown[name] === value)) {
          return false;
        }
        patchState(store, next);
        return true;
      }

      return {
        /**
         * Tải theo truy vấn hiện tại; có `query` thì áp (đã kiểm) các phần đó trước. Dùng cho lần tải đầu của màn hình.
         * `RangeError` khi `page`/`size`/`sort` sai, không gửi request.
         */
        load(query: Partial<ListQuery<F>> = {}): void {
          if (!store._started()) {
            readUrl();
          }
          const page = query.page ?? store.page();
          const size = query.size ?? store.size();
          assertPageAndSize(page, size);
          if (query.sort !== undefined && query.sort !== null) {
            assertSort(query.sort);
          }
          patchState(store, {
            page,
            size,
            ...(query.sort === undefined ? {} : { sort: query.sort }),
            ...(query.filter === undefined ? {} : { filter: query.filter }),
          });
          execute();
        },
        /** Địa chỉ trang vừa đổi (Lùi, Tiến, bấm lại menu): theo địa chỉ mới, không khác gì thì thôi. */
        _followUrl(): void {
          if (store._started() && readUrl()) {
            execute();
          }
        },
        /** Chạy lại đúng truy vấn hiện tại (nút "Thử lại", làm mới). */
        reload(): void {
          execute();
        },
        setPage(page: number, size: number): void {
          assertPageAndSize(page, size);
          patchState(store, { page, size });
          execute();
          writeUrl();
        },
        /** `null` bỏ thứ tự (lõi sắp theo `id`). Về trang 0. */
        setSort(sort: string | null): void {
          if (sort !== null) {
            assertSort(sort);
          }
          patchState(store, { sort, page: 0 });
          execute();
          writeUrl();
        },
        /** Về trang 0 và tải lại. */
        setFilter(filter: F): void {
          patchState(store, { filter, page: 0 });
          execute();
          writeUrl();
        },
      };
    }),
    withHooks((store) => {
      let unwatch: (() => void) | null = null;
      let timer: ReturnType<typeof setTimeout> | null = null;
      const clearTimer = (): void => {
        if (timer !== null) {
          clearTimeout(timer);
          timer = null;
        }
      };
      const router = store._router;
      const ownPath = router === null ? null : pathOf(router);
      let navigations: Subscription | null = null;
      const topic = store._list.topic;
      const updates = topic === undefined ? null : inject(UpdatesService);

      return {
        onInit(): void {
          navigations =
            router?.events.subscribe((event) => {
              // Rời sang trang khác thì kho sắp bị hủy: tham số của trang đó không phải của danh sách này.
              if (event instanceof NavigationEnd && pathOf(router) === ownPath) {
                store._followUrl();
              }
            }) ?? null;
          if (topic === undefined || updates === null) {
            return;
          }
          // Sau 300 ms im lặng mới tải lại; chỉ khi màn hình đã tải ít nhất một lần.
          const schedule = (): void => {
            if (!store._started()) {
              return;
            }
            clearTimer();
            timer = setTimeout(() => {
              timer = null;
              store.reload();
            }, PAGED_LIST_RELOAD_DEBOUNCE_MS);
          };
          unwatch = updates.watch(topic, { changed: schedule, reset: schedule });
        },
        onDestroy(): void {
          navigations?.unsubscribe();
          clearTimer();
          unwatch?.();
          unwatch = null;
        },
      };
    }),
  );
}

/** Đường dẫn của trang hiện tại, bỏ tham số và phần sau dấu `#`. */
function pathOf(router: Router): string {
  return router.url.split(/[?#]/)[0] ?? '/';
}

interface ResolvedConfig<T, F extends object> {
  load(query: ListQuery<F>): Observable<PageResult<T>>;
  topic: string | undefined;
  defaultSort: string | null;
  defaultSize: number;
  defaultFilter: F;
  url: ListUrlConfig<F> | undefined;
}

/** Điền mặc định và kiểm cấu hình: sai là lỗi lập trình nên ném lúc dựng kho. */
function resolveConfig<T, F extends object>(config: PagedListConfig<T, F>): ResolvedConfig<T, F> {
  const defaultSize = config.defaultSize ?? DEFAULT_PAGE_SIZE;
  assertPageAndSize(0, defaultSize);
  const defaultSort = config.defaultSort ?? null;
  if (defaultSort !== null) {
    assertSort(defaultSort);
  }
  return {
    load: (query) => config.load(query),
    topic: config.topic,
    defaultSort,
    defaultSize,
    defaultFilter:
      config.url?.readFilter({} as Partial<Record<keyof F & string, string>>) ?? config.defaultFilter ?? ({} as F),
    url: config.url,
  };
}
