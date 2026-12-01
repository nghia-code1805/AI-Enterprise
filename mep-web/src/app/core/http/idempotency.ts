import { HttpContext, HttpContextToken } from '@angular/common/http';
import { computed, signal, Signal } from '@angular/core';
import { defer, finalize, Observable, retry, throwError, timer } from 'rxjs';
import { ApiError } from '../errors/api-error';

/** Khóa `Idempotency-Key` của một `POST`; `null` là chưa đặt. Chỉ `idempotencyInterceptor` đọc. */
export const IDEMPOTENCY_KEY = new HttpContextToken<string | null>(() => null);

/** 1–128 ký tự `[A-Za-z0-9._:-]`, khớp `docs/api/ma-loi.md` (`MEP-API-IDEMPOTENCY-KEY-INVALID`). */
export const IDEMPOTENCY_KEY_PATTERN = /^[A-Za-z0-9._:-]{1,128}$/;

const IN_PROGRESS = 'MEP-API-IDEMPOTENCY-IN-PROGRESS';

/** Lỗi lập trình giao diện: `POST` tới lõi thiếu khóa hoặc khóa sai dạng. Ném trước khi gửi, không gọi mạng. */
export class IdempotencyKeyError extends Error {
  constructor(message: string) {
    super(message);
    this.name = 'IdempotencyKeyError';
  }
}

/** Kiểm dạng khóa; sai thì ném {@link IdempotencyKeyError} (không đưa giá trị khóa vào thông điệp). */
export function assertValidIdempotencyKey(key: string): void {
  if (!IDEMPOTENCY_KEY_PATTERN.test(key)) {
    throw new IdempotencyKeyError('Idempotency-Key phải gồm 1–128 ký tự trong [A-Za-z0-9._:-].');
  }
}

/** Đặt khóa vào `HttpContext` (tạo mới nếu không truyền) để truyền cho `ApiClient.post(..., { context })`. */
export function withIdempotencyKey(key: string, context: HttpContext = new HttpContext()): HttpContext {
  assertValidIdempotencyKey(key);
  return context.set(IDEMPOTENCY_KEY, key);
}

/**
 * Lỗi lập trình giao diện: gọi `execute()`/`retry()` khi lần trước chưa xong (bấm đúp). Ném thay vì trả lại cùng
 * observable: trả lại một observable lạnh khiến mỗi nơi đăng ký lại gửi thêm một `POST` (cùng khóa nên lõi dedup,
 * nhưng vẫn là hai lần gửi và hai luồng kết quả), còn ném thì chặn từ gốc và nút gửi phải tắt theo `pending`.
 */
export class CommandPendingError extends Error {
  constructor() {
    super('Thao tác đang chạy: chờ xong rồi mới gọi execute()/retry() (tắt nút gửi khi pending() là true).');
    this.name = 'CommandPendingError';
  }
}

export interface IdempotentCommandOptions {
  /** Bộ sinh khóa; mặc định `crypto.randomUUID()`. Tiêm để test. */
  keyGenerator?: () => string;
  /** Chờ giữa hai lần gửi lại khi `MEP-API-IDEMPOTENCY-IN-PROGRESS`; mặc định 2000 ms. */
  inProgressDelayMs?: number;
  /** Số lần gửi lại tối đa khi `IN-PROGRESS`; mặc định 3. */
  inProgressMaxRetries?: number;
}

/**
 * Một thao tác ghi (`POST`) có khóa chống gửi trùng. Mỗi lần người dùng bấm gửi gọi `execute()` (khóa mới); thử lại
 * sau lỗi mạng hay `MEP-API-BUSY` gọi `retry()` (đúng khóa cũ, lõi phát lại kết quả nếu lần trước đã xong).
 *
 * `MEP-API-IDEMPOTENCY-IN-PROGRESS` (cùng khóa đang chạy ở request khác) tự gửi lại cùng khóa tối đa 3 lần, cách
 * 2 giây. `MEP-API-IDEMPOTENCY-KEY-REUSED` (422) không bao giờ tự gửi lại.
 */
export class IdempotentCommand<T> {
  private lastKey: string | null = null;
  private readonly running = signal(0);
  /**
   * `true` từ lúc đăng ký nghe kết quả tới khi xong (thành công, lỗi hoặc hủy), kể cả các lần chờ gửi lại
   * `IN-PROGRESS`. Giao diện dùng để tắt nút gửi.
   */
  readonly pending: Signal<boolean> = computed(() => this.running() > 0);
  private readonly keyGenerator: () => string;
  private readonly delayMs: number;
  private readonly maxRetries: number;

  constructor(
    private readonly send: (key: string) => Observable<T>,
    options: IdempotentCommandOptions = {},
  ) {
    this.keyGenerator = options.keyGenerator ?? (() => crypto.randomUUID());
    this.delayMs = options.inProgressDelayMs ?? 2000;
    this.maxRetries = options.inProgressMaxRetries ?? 3;
  }

  /** Lần gửi mới: khóa mới (sinh ngay lúc gọi, không phải lúc đăng ký nghe). */
  execute(): Observable<T> {
    this.assertNotPending();
    const key = this.keyGenerator();
    assertValidIdempotencyKey(key);
    this.lastKey = key;
    return this.dispatch(key);
  }

  /** Gửi lại đúng khóa của `execute()` gần nhất; chưa từng `execute()` là lỗi lập trình. */
  retry(): Observable<T> {
    this.assertNotPending();
    if (this.lastKey === null) {
      throw new IdempotencyKeyError('Chưa gọi execute() nên chưa có khóa để gửi lại.');
    }
    return this.dispatch(this.lastKey);
  }

  private assertNotPending(): void {
    if (this.pending()) {
      throw new CommandPendingError();
    }
  }

  private dispatch(key: string): Observable<T> {
    const attempt = defer(() => this.send(key)).pipe(
      retry({
        count: this.maxRetries,
        delay: (error: unknown) =>
          error instanceof ApiError && error.code === IN_PROGRESS ? timer(this.delayMs) : throwError(() => error),
      }),
    );
    // Đếm theo lần đăng ký (không theo lần gửi lại bên trong `retry`), trừ lại khi xong, lỗi hoặc hủy.
    return defer(() => {
      this.running.update((count) => count + 1);
      return attempt.pipe(finalize(() => this.running.update((count) => count - 1)));
    });
  }
}
