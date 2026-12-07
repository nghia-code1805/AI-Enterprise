import { DestroyRef, computed, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DocumentStatus } from '@shared/document';
import {
  patchState,
  signalStoreFeature,
  withComputed,
  withHooks,
  withMethods,
  withProps,
  withState,
} from '@ngrx/signals';
import { rxMethod } from '@ngrx/signals/rxjs-interop';
import { catchError, defer, EMPTY, Observable, pipe, switchMap, tap } from 'rxjs';
import type { ApiError } from '../errors/api-error';
import { policyKindFor } from '../errors/error-policy';
import { ErrorPresenter } from '../errors/error-presenter';
import { CommandPendingError, IdempotentCommand, IdempotentCommandOptions } from '../http/idempotency';
import { UpdatesService } from '../updates/updates.service';
import { toStoreError } from './store-error';

/** Ba thao tác chuyển trạng thái của `DocumentLifecycle` mà giao diện gọi (ghi sổ là việc của kế toán, GĐ 1). */
export type DocumentTransition = 'submit' | 'approve' | 'returnToDraft';

/** Thân chứng từ cùng `ETag` nguyên dạng (`"3"`, có dấu nháy) của phản hồi. */
export interface DocumentResult<T> {
  body: T;
  etag: string;
}

export interface DocumentConfig<T, C> {
  /** `GET` một chứng từ kèm `ETag` (thường `ApiClient.getWithETag`). */
  load(id: string): Observable<DocumentResult<T>>;
  /** `PUT`/`PATCH` với `If-Match` = `ifMatch` nguyên chuỗi; trả bản mới và `ETag` mới. */
  save(id: string, changes: C, ifMatch: string): Observable<DocumentResult<T>>;
  /** `POST` chuyển trạng thái với `Idempotency-Key` = `key` (`withIdempotencyKey`); trả bản mới và `ETag` mới. */
  transition(
    id: string,
    action: DocumentTransition,
    ifMatch: string | null,
    key: string,
  ): Observable<DocumentResult<T>>;
  /** Chủ đề của change feed; có thì kho tải lại chứng từ đang mở khi nó đổi. */
  topic?: string;
  /** Tùy chọn của `IdempotentCommand` (thời gian chờ gửi lại `IN-PROGRESS`, bộ sinh khóa); chủ yếu để test. */
  commandOptions?: IdempotentCommandOptions;
}

export interface DocumentState<T> {
  doc: T | null;
  /** `ETag` nguyên chuỗi của `doc` (kể cả dấu nháy), gửi lại nguyên vẹn ở `If-Match`. */
  etag: string | null;
  loading: boolean;
  saving: boolean;
  /** Đang chạy một lần chuyển trạng thái. */
  transitioning: boolean;
  /** Lỗi của thao tác gần nhất (xóa khi thao tác sau bắt đầu hoặc thành công). */
  error: ApiError | null;
  /** Đã gặp 409 `MEP-API-CONFLICT` và chưa tải lại: `doc`/`etag` đang cũ so với máy chủ. */
  conflict: boolean;
  /** Chứng từ đang mở (kể cả khi chưa tải xong). */
  _id: string | null;
}

/** Gọi `retryLast()` khi không có thao tác chuyển trạng thái nào để gửi lại. */
export class NothingToRetryError extends Error {
  constructor() {
    super('Không có thao tác chuyển trạng thái nào để thử lại.');
    this.name = 'NothingToRetryError';
  }
}

const CONFLICT = 'MEP-API-CONFLICT';
const INVALID_STATE = 'MEP-PLT-DOCUMENT-INVALID-STATE';

/** Lỗi mà gửi lại **cùng khóa** có ý nghĩa (tạm thời); các lỗi khác cần người dùng làm lại từ đầu. */
const RETRYABLE_KINDS: ReadonlySet<string> = new Set(['busy-retry', 'retry-same-key', 'numbering-unavailable']);

interface LoadRequest {
  id: string;
  /** Tải ngầm (change feed, sau lỗi trạng thái): lỗi chỉ vào `error`, không hiện thông báo. */
  silent: boolean;
}

/**
 * Tính năng SignalStore cho một chứng từ đang mở: tải kèm `ETag`, lưu với `If-Match`, chuyển trạng thái với
 * `Idempotency-Key`, và tải lại theo change feed.
 *
 * Lỗi: thao tác của người dùng (`load`, `reload`, `save`, `transition`) đặt `error` **và** gọi
 * `ErrorPresenter.present`; tải ngầm chỉ đặt `error`.
 * - 409 `MEP-API-CONFLICT`: `conflict = true`; hộp thoại "đã bị người khác sửa", chọn tải lại thì `reload()` (xóa
 *   `conflict`); không tự ghi đè. Cho tới khi tải lại, `canSave`/`canTransition` sai và change feed không tải ngầm
 *   (tránh đổi `doc` dưới chân người đang sửa).
 * - `MEP-PLT-DOCUMENT-INVALID-STATE`: hiện thông báo rồi tải lại chứng từ (một lần).
 * - `MEP-PLT-SELF-APPROVAL` và các lỗi khác: chỉ `error` và thông báo, không tải lại.
 *
 * Chuyển trạng thái: mỗi `transition` tạo một `IdempotentCommand` mới (khóa mới); `retryLast()` gửi lại **đúng khóa
 * và đúng `ifMatch` của lần đó** (chỉ khi lần đó lỗi tạm thời, xem `RETRYABLE_KINDS`; thành công hay lỗi khác thì
 * không còn gì để thử lại). Đang lưu hay đang chuyển trạng thái mà gọi tiếp ném `CommandPendingError`: giao diện tắt
 * nút theo `canSave`/`canTransition`.
 *
 * Change feed: sự kiện có id đang mở (hoặc `reset`) → tải lại ngầm, **trừ khi** đang lưu, đang chuyển trạng thái hay
 * đang có xung đột; sự kiện bị bỏ qua lúc đó không được phát lại, nhưng phản hồi của chính thao tác ghi đã mang bản
 * mới nhất, và lần hỏi sau của change feed (sự kiện do chính lần ghi này sinh ra) sẽ tải lại một lần nữa vô hại.
 *
 * Đổi sang chứng từ khác (`load(otherId)`) xóa `doc` cũ, hủy mọi lần tải đang bay và bỏ phản hồi của lần ghi đang
 * bay của chứng từ trước. Một lần ghi bắt đầu thì hủy lần tải đang bay (phản hồi tải cũ không đè kết quả ghi).
 *
 * Như `withPagedList`, hãy cấp kho ở mức route/component. State bị đóng băng ở chế độ dev: sao chép `doc` trước khi
 * sửa vào form, và đừng đặt lại form mỗi khi `doc` đổi nếu người dùng đang sửa dở.
 */
export function withDocument<T extends { id: string; status: DocumentStatus }, C = Partial<T>>(
  setup: () => DocumentConfig<T, C>,
) {
  return signalStoreFeature(
    withProps(() => ({ _document: setup() })),
    withState<DocumentState<T>>({
      doc: null,
      etag: null,
      loading: false,
      saving: false,
      transitioning: false,
      error: null,
      conflict: false,
      _id: null,
    }),
    withComputed((store) => {
      const busy = computed(() => store.saving() || store.transitioning());
      const idle = computed(() => store.doc() !== null && !busy() && !store.loading() && !store.conflict());
      return {
        /** Chỉ chứng từ Nháp mới sửa được. */
        canEdit: computed(() => store.doc()?.status === 'DRAFT'),
        isPosted: computed(() => store.doc()?.status === 'POSTED'),
        /** Nên bật nút Lưu: Nháp, rảnh, không xung đột chờ tải lại. */
        canSave: computed(() => store.doc()?.status === 'DRAFT' && idle()),
        /** Nên bật các nút Gửi duyệt/Duyệt/Trả về: đã tải, rảnh, chưa ghi sổ, không xung đột chờ tải lại. */
        canTransition: computed(() => store.doc()?.status !== 'POSTED' && idle()),
      };
    }),
    withMethods((store) => {
      const config = store._document;
      const presenter = inject(ErrorPresenter);
      const destroyRef = inject(DestroyRef);
      /** Tăng mỗi khi mở chứng từ khác: phản hồi ghi của "thế hệ" trước bị bỏ. */
      let epoch = 0;
      let lastCommand: IdempotentCommand<DocumentResult<T>> | null = null;

      const loads = rxMethod<LoadRequest | null>(
        pipe(
          switchMap((request) => {
            if (request === null) {
              return EMPTY; // hủy lần tải đang bay
            }
            const { id, silent } = request;
            patchState(store, { loading: true });
            return defer(() => config.load(id)).pipe(
              tap((result) => {
                if (store._id() === id) {
                  patchState(store, {
                    doc: result.body,
                    etag: result.etag,
                    loading: false,
                    error: null,
                    conflict: false,
                  });
                }
              }),
              catchError((error: unknown) => {
                if (store._id() === id) {
                  const apiError = toStoreError(error);
                  patchState(store, { loading: false, error: apiError });
                  if (!silent) {
                    const again = (): void => {
                      // Đang ghi thì nhường: một GET bắt đầu giữa lúc ghi có thể ghi `doc`/`etag` lùi (xem `reload`).
                      if (store._id() === id && !busy()) {
                        loads({ id, silent: false });
                      }
                    };
                    presenter.present(apiError, { reload: again, retry: again });
                  }
                }
                return EMPTY;
              }),
            );
          }),
        ),
      );

      function busy(): boolean {
        return store.saving() || store.transitioning();
      }

      function openDocument(): { id: string; etag: string | null } {
        const id = store._id();
        if (id === null || store.doc() === null) {
          throw new Error('Chưa mở chứng từ nào: gọi load(id) và chờ tải xong.');
        }
        return { id, etag: store.etag() };
      }

      /** Bắt đầu một lần ghi: hủy lần tải đang bay (kết quả cũ không được đè kết quả ghi) và bật cờ. */
      function startMutation(flag: 'saving' | 'transitioning'): void {
        loads(null);
        patchState(store, flag === 'saving' ? { saving: true } : { transitioning: true });
        patchState(store, { loading: false, error: null });
      }

      function mutate(
        flag: 'saving' | 'transitioning',
        source: Observable<DocumentResult<T>>,
        id: string,
        handlers: { retry: () => void; onSuccess?: () => void; onFailure?: (error: ApiError) => void },
      ): void {
        const generation = epoch;
        const done = flag === 'saving' ? { saving: false } : { transitioning: false };
        source.pipe(takeUntilDestroyed(destroyRef)).subscribe({
          next: (result) => {
            if (generation !== epoch) {
              return;
            }
            patchState(store, { ...done, doc: result.body, etag: result.etag, error: null, conflict: false });
            handlers.onSuccess?.();
          },
          error: (error: unknown) => {
            if (generation !== epoch) {
              return;
            }
            const apiError = toStoreError(error);
            patchState(store, { ...done, error: apiError, conflict: apiError.code === CONFLICT || store.conflict() });
            handlers.onFailure?.(apiError);
            presenter.present(apiError, { reload: () => reload(), retry: handlers.retry });
            if (apiError.code === INVALID_STATE && store._id() === id) {
              loads({ id, silent: true });
            }
          },
        });
      }

      function reload(): void {
        const id = store._id();
        // Đang ghi thì không tải: lần GET bắt đầu sau lúc ghi không hủy được, đọc trước commit mà về sau phản hồi ghi
        // sẽ làm `doc`/`etag` lùi và lần lưu kế tiếp bị 409 oan.
        if (id !== null && !busy()) {
          loads({ id, silent: false });
        }
      }

      function retryLast(): void {
        const command = lastCommand;
        if (command === null) {
          throw new NothingToRetryError();
        }
        if (busy()) {
          throw new CommandPendingError();
        }
        const { id } = openDocument();
        startMutation('transitioning');
        mutate(
          'transitioning',
          defer(() => command.retry()),
          id,
          transitionHandlers(command),
        );
      }

      function transitionHandlers(command: IdempotentCommand<DocumentResult<T>>): {
        retry: () => void;
        onSuccess: () => void;
        onFailure: (error: ApiError) => void;
      } {
        return {
          retry: () => {
            if (lastCommand === command && !busy()) {
              retryLast();
            }
          },
          onSuccess: () => {
            lastCommand = null;
          },
          onFailure: (error) => {
            if (!RETRYABLE_KINDS.has(policyKindFor(error))) {
              lastCommand = null;
            }
          },
        };
      }

      function save(changes: C): void {
        if (busy()) {
          throw new CommandPendingError();
        }
        const { id, etag } = openDocument();
        if (etag === null) {
          throw new Error('Chứng từ chưa có ETag để gửi If-Match.');
        }
        sendSave(id, changes, etag);
      }

      /**
       * Gửi một lần ghi với `If-Match` đã chốt. `etag` đọc đúng một lần lúc bấm: "Thử lại" gửi lại đúng giá trị đó,
       * không đọc lại `etag` của kho (kho có thể đã nhận bản mới của người khác qua tải ngầm). Bản lệch thì lõi trả 409 và
       * hộp thoại xung đột hiện ra; nếu lần đầu thực ra đã ghi mà phản hồi mất thì "Thử lại" cũng ra 409: an toàn.
       */
      function sendSave(id: string, changes: C, ifMatch: string): void {
        startMutation('saving');
        const retry = (): void => {
          if (!busy() && store._id() === id) {
            sendSave(id, changes, ifMatch);
          }
        };
        mutate(
          'saving',
          defer(() => config.save(id, changes, ifMatch)),
          id,
          { retry },
        );
      }

      return {
        /** Mở chứng từ `id`. Chứng từ khác với đang mở thì xóa `doc` cũ ngay. Lỗi hiện thông báo. */
        load(id: string): void {
          if (store._id() === id && busy()) {
            return; // đang ghi: giữ nguyên, xem chú thích ở `reload`
          }
          if (store._id() !== id) {
            epoch++;
            lastCommand = null;
            loads(null);
            patchState(store, {
              _id: id,
              doc: null,
              etag: null,
              saving: false,
              transitioning: false,
              error: null,
              conflict: false,
            });
          }
          loads({ id, silent: false });
        },
        /** Tải lại chứng từ đang mở (nút tải lại, chọn "tải lại" ở hộp thoại xung đột). Lỗi hiện thông báo. */
        reload,
        /** Tải lại ngầm (change feed, nội bộ): lỗi chỉ vào `error`. */
        _reloadQuietly(): void {
          const id = store._id();
          if (id !== null) {
            loads({ id, silent: true });
          }
        },
        /** `PUT` với `If-Match` = `etag` đang giữ. Ném `CommandPendingError` nếu đang lưu hay chuyển trạng thái. */
        save,
        /**
         * Chuyển trạng thái: một `IdempotentCommand` mới (khóa mới) cho mỗi lần gọi. Ném `CommandPendingError` nếu
         * đang lưu hay chuyển trạng thái.
         */
        transition(action: DocumentTransition): void {
          if (busy()) {
            throw new CommandPendingError();
          }
          const { id, etag } = openDocument();
          // `ifMatch` chốt lúc bấm: gửi lại cùng khóa thì cũng cùng `If-Match`, dù `etag` của kho đã đổi.
          const command = new IdempotentCommand<DocumentResult<T>>(
            (key) => config.transition(id, action, etag, key),
            config.commandOptions,
          );
          lastCommand = command;
          startMutation('transitioning');
          mutate(
            'transitioning',
            defer(() => command.execute()),
            id,
            transitionHandlers(command),
          );
        },
        /** Gửi lại lần chuyển trạng thái vừa lỗi tạm thời, đúng khóa cũ. */
        retryLast,
      };
    }),
    withHooks((store) => {
      const topic = store._document.topic;
      const updates = topic === undefined ? null : inject(UpdatesService);
      let unwatch: (() => void) | null = null;

      /** Tải ngầm được không: đã mở chứng từ, không đang ghi, không có xung đột chờ người dùng quyết. */
      const mayReload = (): boolean =>
        store._id() !== null && !store.saving() && !store.transitioning() && !store.conflict();

      return {
        onInit(): void {
          if (topic === undefined || updates === null) {
            return;
          }
          unwatch = updates.watch(topic, {
            changed: (ids) => {
              const id = store._id();
              if (id !== null && ids.includes(id) && mayReload()) {
                store._reloadQuietly();
              }
            },
            reset: () => {
              if (mayReload()) {
                store._reloadQuietly();
              }
            },
          });
        },
        onDestroy(): void {
          unwatch?.();
          unwatch = null;
        },
      };
    }),
  );
}
