import { DestroyRef, computed, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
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

/** Thân bản ghi cùng `ETag` nguyên dạng (`"3"`, có dấu nháy) của phản hồi. */
export interface RecordResult<T> {
  body: T;
  etag: string;
  /** Mã HTTP khi nơi gọi cần phân biệt (`200` đã có hiệu lực, `202` chờ duyệt). */
  status?: number;
}

/** Lời kèm theo một lần chuyển trạng thái. */
export interface TransitionInput {
  /** Ý kiến của người thao tác (ADR 0026); bắt buộc khi trả về nháp. */
  comment: string | null;
  /** Lý do dùng ngoại lệ tách nhiệm (ADR 0022); `null` là không dùng. */
  exceptionReason: string | null;
  /** Nội dung riêng của thao tác, khi ý kiến không đủ (nhà cung cấp được chọn, ngày của phiếu đảo). */
  data?: unknown;
}

export interface RecordConfig<T, C, A extends string, N> {
  /** `GET` một bản ghi kèm `ETag` (thường `ApiClient.getWithETag`). */
  load(id: string): Observable<RecordResult<T>>;
  /** `PUT`/`PATCH` với `If-Match` = `ifMatch` nguyên chuỗi; trả bản mới và `ETag` mới (`ApiClient.putWithETag`). */
  save(id: string, changes: C, ifMatch: string): Observable<RecordResult<T>>;
  /** `POST` chuyển trạng thái với `Idempotency-Key` = `key` (`withIdempotencyKey`); trả bản mới và `ETag` mới. */
  transition(
    id: string,
    action: A,
    ifMatch: string | null,
    key: string,
    input: TransitionInput,
  ): Observable<RecordResult<T>>;
  /** `POST` lập mới với `Idempotency-Key` = `key`; màn hình không lập mới thì bỏ. */
  create?(input: N, key: string): Observable<RecordResult<T>>;
  /** `DELETE` bản nháp với `If-Match` = `ifMatch`; phát một lần khi xong; loại không xóa được thì bỏ. */
  remove?(id: string, ifMatch: string): Observable<unknown>;
  /** Chủ đề của change feed; có thì kho tải lại bản ghi đang mở khi nó đổi. */
  topic?: string;
  /** Tùy chọn của `IdempotentCommand` (thời gian chờ gửi lại `IN-PROGRESS`, bộ sinh khóa); chủ yếu để test. */
  commandOptions?: IdempotentCommandOptions;
}

export interface RecordState<T> {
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
  /** Người dùng đang sửa (`beginEdit`): change feed không được đổi `doc`/`etag` dưới chân họ. */
  editing: boolean;
  /** Có thay đổi của người khác tới trong lúc đang sửa; `endEdit` sẽ tải lại. */
  _missedChange: boolean;
  /** Bản ghi đang mở (kể cả khi chưa tải xong). */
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
/** `MEP-PLT-DOCUMENT-INVALID-STATE`, `MEP-MD-INVALID-STATE`…: trạng thái ở máy chủ khác trạng thái trên màn hình. */
const INVALID_STATE = /^MEP-[A-Z]+-(DOCUMENT-)?INVALID-STATE$/;

/** Lỗi mà gửi lại **cùng khóa** có ý nghĩa (tạm thời); các lỗi khác cần người dùng làm lại từ đầu. */
const RETRYABLE_KINDS: ReadonlySet<string> = new Set(['busy-retry', 'retry-same-key', 'numbering-unavailable']);

/** Một `POST` đang gửi hoặc vừa lỗi tạm thời, giữ lại để gửi lại đúng khóa. `id` là `null` khi lập mới. */
interface Posted<T> {
  command: IdempotentCommand<RecordResult<T>>;
  id: string | null;
  flag: 'saving' | 'transitioning';
  onSuccess: ((result: RecordResult<T>) => void) | undefined;
}

interface LoadRequest {
  id: string;
  /** Tải ngầm (change feed, sau lỗi trạng thái): lỗi chỉ vào `error`, không hiện thông báo. */
  silent: boolean;
}

/**
 * Tính năng SignalStore cho một bản ghi đang mở (dữ liệu chủ, và là lõi của `withDocument` cho chứng từ): tải kèm `ETag`, lập mới,
 * lưu với `If-Match`, chuyển trạng thái với `Idempotency-Key`, xóa, và tải lại theo change feed.
 *
 * Lỗi: thao tác của người dùng đặt `error` **và** gọi `ErrorPresenter.present`; tải ngầm chỉ đặt `error`. Form đọc `error()` để
 * đưa `errors[]` vào từng ô (`applyFieldErrors`).
 * - 409 `MEP-API-CONFLICT`: `conflict = true`; hộp thoại "đã bị người khác sửa", chọn tải lại thì `reload()` (xóa
 *   `conflict`); không tự ghi đè. Cho tới khi tải lại, `idle` sai và change feed không tải ngầm.
 * - Mã `…-INVALID-STATE`: hiện thông báo rồi tải lại bản ghi (một lần).
 * - Lỗi khác: chỉ `error` và thông báo, không tải lại. Tải ngầm về đúng phiên bản đang giữ thì `error` ở lại.
 *
 * **Đang sửa thì không đổi bản đang giữ.** Màn hình gọi `beginEdit()` khi mở form và `endEdit()` khi đóng. Trong lúc đó change feed
 * không tải lại: nếu tải, `etag` mới sẽ được gửi kèm nội dung người dùng gõ trên bản cũ và lõi không còn cách nào biết là đang ghi
 * đè người khác. Giữ `etag` cũ thì lần lưu ra 409 và người dùng được hỏi. `doc` vì vậy chỉ đổi trong lúc sửa khi chính người dùng
 * lưu hoặc chọn tải lại: form cứ chép lại `doc` mỗi khi nó đổi.
 *
 * Chuyển trạng thái và lập mới: mỗi lần gọi tạo một `IdempotentCommand` mới (khóa mới); `retryLast()` gửi lại **đúng khóa và đúng
 * `ifMatch` của lần đó** (chỉ khi lần đó lỗi tạm thời, xem `RETRYABLE_KINDS`). Đang ghi mà gọi tiếp ném `CommandPendingError`:
 * giao diện tắt nút theo `idle`.
 *
 * Change feed: sự kiện có id đang mở (hoặc `reset`) thì tải lại ngầm, **trừ khi** đang ghi, đang sửa hay đang có xung đột.
 *
 * Đổi sang bản ghi khác (`load(otherId)`) xóa `doc` cũ, hủy mọi lần tải đang bay và bỏ phản hồi của lần ghi đang bay của bản ghi
 * trước. Một lần ghi bắt đầu thì hủy lần tải đang bay (phản hồi tải cũ không đè kết quả ghi).
 *
 * Như `withPagedList`, hãy cấp kho ở mức route/component. State bị đóng băng ở chế độ dev: sao chép `doc` trước khi sửa vào form.
 */
export function withRecord<T extends { id: string }, C, A extends string, N = C>(
  setup: () => RecordConfig<T, C, A, N>,
) {
  return signalStoreFeature(
    withProps(() => ({ _record: setup() })),
    withState<RecordState<T>>({
      doc: null,
      etag: null,
      loading: false,
      saving: false,
      transitioning: false,
      error: null,
      conflict: false,
      editing: false,
      _missedChange: false,
      _id: null,
    }),
    withComputed((store) => ({
      /** Rảnh để bấm một thao tác: đã tải, không đang tải hay ghi, không có xung đột chờ tải lại. */
      idle: computed(
        () =>
          store.doc() !== null && !store.saving() && !store.transitioning() && !store.loading() && !store.conflict(),
      ),
    })),
    withMethods((store) => {
      const config = store._record;
      const presenter = inject(ErrorPresenter);
      const destroyRef = inject(DestroyRef);
      /** Tăng mỗi khi mở bản ghi khác: phản hồi ghi của "thế hệ" trước bị bỏ. */
      let epoch = 0;
      let lastCommand: Posted<T> | null = null;
      /** Lỗi của lần tải gần nhất; lỗi khác ở `error` là của một thao tác của người dùng. */
      let loadError: ApiError | null = null;

      /**
       * Tải ngầm về đúng bản đang giữ (change feed báo lại một thay đổi đã có trên màn hình) thì lý do lõi vừa từ chối vẫn còn đúng và
       * người dùng có thể đang đọc: giữ lại. Bản đã đổi thì lý do đó có thể hết đúng, nên xóa.
       */
      const errorAfterLoad = (silent: boolean, etag: string): ApiError | null =>
        silent && etag === store.etag() && store.error() !== loadError ? store.error() : null;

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
                  const error = errorAfterLoad(silent, result.etag);
                  loadError = null;
                  patchState(store, {
                    doc: result.body,
                    etag: result.etag,
                    loading: false,
                    error,
                    conflict: false,
                    _missedChange: false,
                  });
                }
              }),
              catchError((error: unknown) => {
                if (store._id() === id) {
                  const apiError = toStoreError(error);
                  loadError = apiError;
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

      function openRecord(): { id: string; etag: string | null } {
        const id = store._id();
        if (id === null || store.doc() === null) {
          throw new Error('Chưa mở bản ghi nào: gọi load(id) và chờ tải xong.');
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
        source: Observable<RecordResult<T>>,
        id: string | null,
        handlers: {
          retry: () => void;
          onSuccess?: (result: RecordResult<T>) => void;
          onFailure?: (error: ApiError) => void;
        },
      ): void {
        const generation = epoch;
        const done = flag === 'saving' ? { saving: false } : { transitioning: false };
        source.pipe(takeUntilDestroyed(destroyRef)).subscribe({
          next: (result) => {
            if (generation !== epoch) {
              return;
            }
            patchState(store, {
              ...done,
              _id: result.body.id,
              doc: result.body,
              etag: result.etag,
              error: null,
              conflict: false,
              _missedChange: false,
            });
            handlers.onSuccess?.(result);
          },
          error: (error: unknown) => {
            if (generation !== epoch) {
              return;
            }
            const apiError = toStoreError(error);
            patchState(store, { ...done, error: apiError, conflict: apiError.code === CONFLICT || store.conflict() });
            handlers.onFailure?.(apiError);
            presenter.present(apiError, { reload: () => reload(), retry: handlers.retry });
            if (id !== null && INVALID_STATE.test(apiError.code) && store._id() === id) {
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
        const last = lastCommand;
        if (last === null) {
          throw new NothingToRetryError();
        }
        if (busy()) {
          throw new CommandPendingError();
        }
        send(last, () => last.command.retry());
      }

      /** Gửi một `POST` có khóa: lần đầu là `execute`, gửi lại là `retry` cùng khóa. */
      function send(posted: Posted<T>, start: () => Observable<RecordResult<T>>): void {
        lastCommand = posted;
        startMutation(posted.flag);
        mutate(posted.flag, defer(start), posted.id, postHandlers(posted));
      }

      function postHandlers(posted: Posted<T>): {
        retry: () => void;
        onSuccess: (result: RecordResult<T>) => void;
        onFailure: (error: ApiError) => void;
      } {
        return {
          retry: () => {
            if (lastCommand === posted && !busy()) {
              retryLast();
            }
          },
          onSuccess: (result) => {
            lastCommand = null;
            posted.onSuccess?.(result);
          },
          onFailure: (error) => {
            if (!RETRYABLE_KINDS.has(policyKindFor(error))) {
              lastCommand = null;
            }
          },
        };
      }

      function save(changes: C, onSuccess?: (result: RecordResult<T>) => void): void {
        if (busy()) {
          throw new CommandPendingError();
        }
        const { id, etag } = openRecord();
        if (etag === null) {
          throw new Error('Bản ghi chưa có ETag để gửi If-Match.');
        }
        sendSave(id, changes, etag, onSuccess);
      }

      /**
       * Gửi một lần ghi với `If-Match` đã chốt. `etag` đọc đúng một lần lúc bấm: "Thử lại" gửi lại đúng giá trị đó,
       * không đọc lại `etag` của kho (kho có thể đã nhận bản mới của người khác qua tải ngầm). Bản lệch thì lõi trả 409 và
       * hộp thoại xung đột hiện ra; nếu lần đầu thực ra đã ghi mà phản hồi mất thì "Thử lại" cũng ra 409: an toàn.
       */
      function sendSave(
        id: string,
        changes: C,
        ifMatch: string,
        onSuccess: ((result: RecordResult<T>) => void) | undefined,
      ): void {
        startMutation('saving');
        const retry = (): void => {
          if (!busy() && store._id() === id) {
            sendSave(id, changes, ifMatch, onSuccess);
          }
        };
        mutate(
          'saving',
          defer(() => config.save(id, changes, ifMatch)),
          id,
          { retry, ...(onSuccess === undefined ? {} : { onSuccess }) },
        );
      }

      function sendRemove(request: () => Observable<unknown>, id: string, onSuccess: (() => void) | undefined): void {
        const generation = epoch;
        startMutation('saving');
        defer(request)
          .pipe(takeUntilDestroyed(destroyRef))
          .subscribe({
            error: (error: unknown) => {
              if (generation !== epoch) {
                return;
              }
              const apiError = toStoreError(error);
              patchState(store, {
                saving: false,
                error: apiError,
                conflict: apiError.code === CONFLICT || store.conflict(),
              });
              const retry = (): void => {
                if (!busy() && store._id() === id) {
                  sendRemove(request, id, onSuccess);
                }
              };
              presenter.present(apiError, { reload: () => reload(), retry });
              if (INVALID_STATE.test(apiError.code) && store._id() === id) {
                loads({ id, silent: true });
              }
            },
            // Nghe `next` chứ không `complete`: màn hình đóng giữa chừng cũng làm luồng hoàn tất.
            next: () => {
              if (generation !== epoch) {
                return;
              }
              epoch++;
              patchState(store, { saving: false, _id: null, doc: null, etag: null, error: null, conflict: false });
              onSuccess?.();
            },
          });
      }

      return {
        /** Mở bản ghi `id`. Bản ghi khác với đang mở thì xóa `doc` cũ ngay. Lỗi hiện thông báo. */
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
              editing: false,
              _missedChange: false,
            });
          }
          loads({ id, silent: false });
        },
        /** Tải lại bản ghi đang mở (nút tải lại, chọn "tải lại" ở hộp thoại xung đột). Lỗi hiện thông báo. */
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
         * đang ghi. `onSuccess` chạy sau khi `doc` đã là bản mới.
         */
        transition(
          action: A,
          input: Partial<TransitionInput> = {},
          onSuccess?: (result: RecordResult<T>) => void,
        ): void {
          if (busy()) {
            throw new CommandPendingError();
          }
          const { id, etag } = openRecord();
          const said: TransitionInput = {
            comment: input.comment ?? null,
            exceptionReason: input.exceptionReason ?? null,
            ...(input.data === undefined ? {} : { data: input.data }),
          };
          // `ifMatch` chốt lúc bấm: gửi lại cùng khóa thì cũng cùng `If-Match`, dù `etag` của kho đã đổi.
          const command = new IdempotentCommand<RecordResult<T>>(
            (key) => config.transition(id, action, etag, key, said),
            config.commandOptions,
          );
          send({ command, id, flag: 'transitioning', onSuccess }, () => command.execute());
        },
        /** Lập mới. Xong thì bản ghi vừa lập thành bản đang mở; màn hình chuyển sang địa chỉ của nó ở `onSuccess`. */
        create(input: N, onSuccess?: (result: RecordResult<T>) => void): void {
          if (busy()) {
            throw new CommandPendingError();
          }
          const create = config.create?.bind(config);
          if (create === undefined) {
            throw new Error('Kho này không khai create().');
          }
          const command = new IdempotentCommand<RecordResult<T>>((key) => create(input, key), config.commandOptions);
          send({ command, id: null, flag: 'saving', onSuccess }, () => command.execute());
        },
        /** Xóa bản nháp đang mở với `If-Match` = `etag` đang giữ. Xong thì kho trống; màn hình tự rời đi ở `onSuccess`. */
        remove(onSuccess?: () => void): void {
          if (busy()) {
            throw new CommandPendingError();
          }
          const { id, etag } = openRecord();
          const remove = config.remove?.bind(config);
          if (remove === undefined || etag === null) {
            throw new Error('Kho này không khai remove(), hoặc bản ghi chưa có ETag.');
          }
          sendRemove(() => remove(id, etag), id, onSuccess);
        },
        /** Bắt đầu sửa (lỗi của lần trước bị xóa): từ đây change feed không đổi `doc`/`etag` nữa (xem mô tả của tính năng). */
        beginEdit(): void {
          patchState(store, { editing: true, error: null });
        },
        /** Thôi sửa (đã lưu hoặc bỏ). Có thay đổi của người khác tới trong lúc sửa thì tải lại ngay. */
        endEdit(): void {
          const missed = store._missedChange();
          const id = store._id();
          patchState(store, { editing: false, _missedChange: false });
          if (missed && id !== null && !busy() && !store.conflict()) {
            loads({ id, silent: true });
          }
        },
        _noteMissedChange(): void {
          patchState(store, { _missedChange: true });
        },
        /** Gửi lại lần chuyển trạng thái (hoặc lập mới) vừa lỗi tạm thời, đúng khóa cũ. */
        retryLast,
      };
    }),
    withHooks((store) => {
      const topic = store._record.topic;
      const updates = topic === undefined ? null : inject(UpdatesService);
      let unwatch: (() => void) | null = null;

      /** Tải ngầm nếu được: đã mở bản ghi, không đang ghi, không có xung đột chờ người dùng quyết. Đang sửa thì chỉ ghi nhớ. */
      const reloadIfAllowed = (): void => {
        if (store._id() === null || store.saving() || store.transitioning() || store.conflict()) {
          return;
        }
        if (store.editing()) {
          store._noteMissedChange();
        } else {
          store._reloadQuietly();
        }
      };

      return {
        onInit(): void {
          if (topic === undefined || updates === null) {
            return;
          }
          unwatch = updates.watch(topic, {
            changed: (ids) => {
              const id = store._id();
              if (id !== null && ids.includes(id)) {
                reloadIfAllowed();
              }
            },
            reset: reloadIfAllowed,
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
