import { HttpContext } from '@angular/common/http';
import { DestroyRef, DOCUMENT, inject, Injectable, signal } from '@angular/core';
import { ApiClient } from '@api/api-client';
import type { UpdatesData, UpdatesResponses } from '@api/generated';
import { Subscription } from 'rxjs';
import { SILENT_ERRORS, SKIP_RETRY } from '../http/http-context';

/** Bên nghe thay đổi của một chủ đề (`topic`) trên change feed. */
export interface UpdatesListener {
  /** Các bản ghi của chủ đề vừa đổi (theo thứ tự lõi trả về, đã gộp các mục cùng chủ đề). */
  changed(ids: readonly string[]): void;
  /** Mốc phiên bản đã quá cũ hoặc ở tương lai: tải lại toàn bộ dữ liệu của chủ đề (không biết cái nào đổi). */
  reset(): void;
}

interface Registration {
  readonly listener: UpdatesListener;
}

/** Số lần lỗi liền kề để coi là mất kết nối. */
const CONNECTION_LOST_AFTER = 3;

/**
 * Một vòng hỏi `GET /api/updates` cho cả ứng dụng (ADR 0007): 15 giây một lần, ngừng khi tab ẩn, giãn cách khi lỗi.
 *
 * Máy trạng thái:
 * - `start()`: đang chạy thì bỏ qua; ngược lại đặt `running`, tab hiện thì hỏi ngay, tab ẩn thì chờ tới lúc hiện.
 * - Mỗi lúc chỉ có **một** request đang bay và **một** timer (chuỗi `setTimeout`, không `setInterval`). Hỏi khi đang
 *   có request bay bị bỏ qua; request đang bay mà tab ẩn rồi hiện lại không sinh timer thứ hai vì timer chỉ được hẹn
 *   khi request xong.
 * - Thành công: lỗi về 0, lưu `version` nguyên chuỗi (không bao giờ ép số), `reset` thì mọi listener nhận `reset()`,
 *   ngược lại `changes` gom theo `topic` rồi gọi `changed(ids)`. `hasMore` thì hỏi tiếp ngay (tối đa
 *   {@link UpdatesService.MAX_FOLLOW_UPS} lần liền), ngược lại hẹn 15 giây; chỉ hẹn/hỏi tiếp khi tab hiện.
 * - Lỗi: 401 thì dừng hẳn (đăng nhập lại là việc của `problemInterceptor`/`AuthService`, ở đây không gọi thêm);
 *   lỗi khác thì tăng bộ đếm, hẹn sau `min(15 s × 2^lỗi, 300 s)`; từ lần lỗi thứ 3 liền `connectionLost` bật.
 *   Thân 200 sai dạng (không có `version` chuỗi hay `changes` mảng) tính như lỗi và giữ `version` cũ. Hiện lại tab khi
 *   đang giãn cách chỉ hẹn phần còn lại của giãn cách, không hỏi ngay.
 * - `stop()` hủy timer và request đang bay (phản hồi trễ không bao giờ tới listener), gỡ trình nghe
 *   `visibilitychange`. `resetVersion` quên mốc phiên bản: phải dùng khi đăng xuất hay đổi người dùng, nếu không
 *   người kế tiếp hỏi với mốc của người trước.
 *
 * Chưa tự chạy: `start()`/`stop()` do lớp vỏ ứng dụng gọi theo trạng thái đăng nhập; kho dữ liệu đăng ký bằng `watch`.
 */
@Injectable({ providedIn: 'root' })
export class UpdatesService {
  /** ADR 0007: viết cứng, không đọc từ `config.json` (e2e dùng đồng hồ giả). */
  static readonly INTERVAL_MS = 15_000;
  static readonly MAX_BACKOFF_MS = 300_000;
  static readonly MAX_FOLLOW_UPS = 10;

  private readonly api = inject(ApiClient);
  private readonly document = inject(DOCUMENT);

  private readonly runningState = signal(false);
  private readonly connectionLostState = signal(false);
  readonly running = this.runningState.asReadonly();
  /** Từ 3 lần lỗi liền; tắt khi một lần hỏi thành công (hoặc `stop()`). */
  readonly connectionLost = this.connectionLostState.asReadonly();

  private readonly registrations = new Map<string, Set<Registration>>();
  private readonly anyListeners = new Set<() => void>();
  private readonly context = new HttpContext().set(SKIP_RETRY, true).set(SILENT_ERRORS, true);

  /** Mốc phiên bản của lần trả lời trước, nguyên chuỗi; `null` ở lần hỏi đầu. */
  private version: string | null = null;
  private failures = 0;
  private followUps = 0;
  private timer: ReturnType<typeof setTimeout> | null = null;
  /** Thời điểm (ms) dự kiến hỏi lần kế khi đang giãn cách do lỗi; để tab hiện lại chờ đúng phần còn lại. */
  private retryDueAt = 0;
  /** Request đang bay; so sánh danh tính để bỏ phản hồi của request đã bị `stop()` hủy. */
  private inFlight: Subscription | null = null;
  private readonly onVisibilityChange = (): void => this.handleVisibilityChange();

  constructor() {
    inject(DestroyRef).onDestroy(() => this.stop());
  }

  start(): void {
    if (this.runningState()) {
      return;
    }
    this.runningState.set(true);
    this.document.addEventListener('visibilitychange', this.onVisibilityChange);
    if (this.isVisible()) {
      this.poll(false);
    }
  }

  stop(options: { resetVersion?: boolean } = {}): void {
    this.clearTimer();
    const pending = this.inFlight;
    this.inFlight = null;
    pending?.unsubscribe();
    this.document.removeEventListener('visibilitychange', this.onVisibilityChange);
    this.runningState.set(false);
    this.failures = 0;
    this.followUps = 0;
    this.connectionLostState.set(false);
    if (options.resetVersion === true) {
      this.version = null;
    }
  }

  /** Đăng ký nghe một chủ đề; trả hàm hủy (gọi lại nhiều lần cũng được, kể cả ngay trong callback). */
  watch(topic: string, listener: UpdatesListener): () => void {
    const registration: Registration = { listener };
    let set = this.registrations.get(topic);
    if (set === undefined) {
      set = new Set<Registration>();
      this.registrations.set(topic, set);
    }
    set.add(registration);
    return () => {
      const current = this.registrations.get(topic);
      current?.delete(registration);
      if (current?.size === 0) {
        this.registrations.delete(topic);
      }
    };
  }

  /**
   * Nghe mọi thay đổi, không phân biệt chủ đề: một lần gọi cho mỗi phản hồi có gì đổi. Dành cho số liệu tổng hợp từ nhiều loại
   * (hàng chờ duyệt); màn hình của một loại thì dùng `watch`. Trả hàm hủy.
   */
  watchAny(listener: () => void): () => void {
    const own = (): void => listener();
    this.anyListeners.add(own);
    return () => this.anyListeners.delete(own);
  }

  private isVisible(): boolean {
    return this.document.visibilityState !== 'hidden';
  }

  private handleVisibilityChange(): void {
    if (!this.runningState()) {
      return;
    }
    if (!this.isVisible()) {
      this.clearTimer();
      return;
    }
    if (this.failures > 0) {
      // Đang giãn cách do lỗi: hiện lại tab không được vượt giãn cách. Request đang bay thì khi xong nó tự hẹn.
      if (this.inFlight === null) {
        const remaining = this.retryDueAt - Date.now();
        if (remaining > 0) {
          this.schedule(remaining);
        } else {
          this.poll(false);
        }
      }
      return;
    }
    this.poll(false);
  }

  private clearTimer(): void {
    if (this.timer !== null) {
      clearTimeout(this.timer);
      this.timer = null;
    }
  }

  private schedule(delayMs: number): void {
    this.clearTimer();
    if (!this.runningState() || !this.isVisible()) {
      return;
    }
    this.timer = setTimeout(() => {
      this.timer = null;
      this.poll(false);
    }, delayMs);
  }

  /** Hỏi một lần. Bỏ qua khi đã dừng hoặc còn request đang bay. `followUp`: lần hỏi tiếp ngay do `hasMore`. */
  private poll(followUp: boolean): void {
    if (!this.runningState() || this.inFlight !== null) {
      return;
    }
    this.clearTimer();
    if (!followUp) {
      this.followUps = 0;
    }
    const subscription = new Subscription();
    this.inFlight = subscription;
    const query = this.version === null ? undefined : { since: this.version };
    subscription.add(
      this.api
        .get<UpdatesData, UpdatesResponses>(
          query === undefined ? { url: '/api/updates' } : { url: '/api/updates', query },
          { context: this.context },
        )
        .subscribe({
          next: (response) => {
            if (this.inFlight === subscription) {
              this.inFlight = null;
              if (isUpdatesResponse(response)) {
                this.onSuccess(response);
              } else {
                // Thân 200 sai dạng (proxy, lõi lỗi): như một lần lỗi, giữ `version` cũ, vòng không được chết.
                this.onFailure(new Error('Thân phản hồi /api/updates sai dạng'));
              }
            }
          },
          error: (error: unknown) => {
            if (this.inFlight === subscription) {
              this.inFlight = null;
              this.onFailure(error);
            }
          },
        }),
    );
  }

  private onSuccess(response: UpdatesResponses[200]): void {
    this.failures = 0;
    this.connectionLostState.set(false);
    this.version = response.version;
    if (response.reset) {
      this.dispatchReset();
    } else {
      this.dispatchChanges(response.changes);
    }
    if (response.reset || response.changes.length > 0) {
      this.dispatchAny();
    }
    // Một listener có thể đã gọi `stop()` (hoặc `stop()` rồi `start()`, khi đó đã có request mới đang bay).
    if (!this.runningState() || this.inFlight !== null) {
      return;
    }
    if (response.hasMore && this.followUps < UpdatesService.MAX_FOLLOW_UPS) {
      if (this.isVisible()) {
        this.followUps++;
        this.poll(true);
      }
      return;
    }
    this.schedule(UpdatesService.INTERVAL_MS);
  }

  private onFailure(error: unknown): void {
    if (statusOf(error) === 401) {
      this.stop();
      return;
    }
    this.failures++;
    if (this.failures >= CONNECTION_LOST_AFTER) {
      this.connectionLostState.set(true);
    }
    const delay = Math.min(UpdatesService.INTERVAL_MS * 2 ** this.failures, UpdatesService.MAX_BACKOFF_MS);
    this.retryDueAt = Date.now() + delay;
    this.schedule(delay);
  }

  private dispatchChanges(changes: readonly { topic: string; ids: readonly string[] }[]): void {
    const byTopic = new Map<string, string[]>();
    for (const change of changes) {
      const ids = byTopic.get(change.topic);
      if (ids === undefined) {
        byTopic.set(change.topic, [...change.ids]);
      } else {
        ids.push(...change.ids);
      }
    }
    for (const [topic, ids] of byTopic) {
      for (const registration of this.snapshot(topic)) {
        this.invoke(topic, registration, () => registration.listener.changed(ids));
      }
    }
  }

  private dispatchAny(): void {
    for (const listener of [...this.anyListeners]) {
      if (!this.anyListeners.has(listener)) {
        continue;
      }
      try {
        listener();
      } catch (error) {
        console.error('Bên nghe mọi thay đổi ném lỗi khi nhận cập nhật.', error);
      }
    }
  }

  private dispatchReset(): void {
    for (const topic of [...this.registrations.keys()]) {
      for (const registration of this.snapshot(topic)) {
        this.invoke(topic, registration, () => registration.listener.reset());
      }
    }
  }

  private snapshot(topic: string): Registration[] {
    return [...(this.registrations.get(topic) ?? [])];
  }

  /** Gọi một listener; bỏ qua nếu đã bị hủy trong lúc phát; lỗi của nó không chặn ai khác. */
  private invoke(topic: string, registration: Registration, call: () => void): void {
    if (this.registrations.get(topic)?.has(registration) !== true) {
      return;
    }
    try {
      call();
    } catch (error) {
      console.error(`Listener của chủ đề "${topic}" ném lỗi khi nhận cập nhật.`, error);
    }
  }
}

/** Thân 200 đúng hợp đồng: `version` là chuỗi không rỗng, `changes` là mảng các `{topic, ids}` hợp lệ. */
function isUpdatesResponse(value: unknown): value is UpdatesResponses[200] {
  if (typeof value !== 'object' || value === null) {
    return false;
  }
  const { version, changes } = value as { version?: unknown; changes?: unknown };
  return (
    typeof version === 'string' &&
    version !== '' &&
    Array.isArray(changes) &&
    changes.every((change: unknown) => {
      if (typeof change !== 'object' || change === null) {
        return false;
      }
      const { topic, ids } = change as { topic?: unknown; ids?: unknown };
      return typeof topic === 'string' && Array.isArray(ids) && ids.every((id: unknown) => typeof id === 'string');
    })
  );
}

/** Status HTTP của lỗi (`ApiError` hoặc `HttpErrorResponse` đều có `status`); không có thì 0. */
function statusOf(error: unknown): number {
  if (typeof error === 'object' && error !== null && 'status' in error) {
    const status = (error as { status: unknown }).status;
    return typeof status === 'number' ? status : 0;
  }
  return 0;
}
