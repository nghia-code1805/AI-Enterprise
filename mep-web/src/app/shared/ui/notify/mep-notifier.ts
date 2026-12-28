import { DestroyRef, inject, Injectable, signal } from '@angular/core';
import { Observable, ReplaySubject } from 'rxjs';
import { Confirmation, ConfirmationService, MessageService, ToastMessageOptions } from 'primeng/api';
import { ErrorNotice, InfoNotice, Notifier, NotifyAction, Question, QuestionAnswer } from '@shared/notify/notifier';

/** Dữ liệu đi kèm một toast lỗi (qua `ToastMessageOptions.data`), mẫu của `mep-notify-host` đọc để hiện mã và nút. */
export interface MepToastData {
  readonly traceId?: string;
  readonly actions: readonly NotifyAction[];
  /** Khóa gộp lỗi trùng (tiêu đề + nội dung); có thì `toastClosed` trả khóa về khi toast đóng. */
  readonly dedupeKey?: string;
}

/** Hộp thoại xác nhận của PrimeNG kèm `traceId` (cùng đối tượng đi tới mẫu `#message`, nên mang theo được). */
export interface ConflictConfirmation extends Confirmation {
  traceId?: string;
}

type ConflictAnswer = 'reload' | 'cancel';

/** Thời gian tự đóng của thông báo thông tin (mili giây). */
const INFO_LIFE_MS = 5000;

/**
 * Bản cài đặt `Notifier` bằng toast và hộp thoại xác nhận của PrimeNG. Chỉ truyền **văn bản thuần**: toast hiện
 * `summary` và `detail` bằng nội suy của Angular (không `innerHTML`); hộp thoại xác nhận của PrimeNG mặc định dựng
 * `message` bằng `[innerHTML]`, nên `mep-notify-host` thay bằng mẫu `#message` hiện văn bản (xem ở đó).
 *
 * Lỗi giữ trên màn hình cho tới khi người dùng đóng (cần thời gian chép `traceId` hay bấm nút hành động); thông tin
 * tự đóng sau 5 giây. Để lỗi không chất đống, lỗi **không có nút hành động** mà trùng tiêu đề và nội dung với một toast
 * đang mở thì bị gộp (toast cũ giữ nguyên, kể cả `traceId` của nó); lỗi có nút luôn hiện vì nút mới phải tới tay người
 * dùng. `mep-notify-host` báo `toastClosed` khi người dùng đóng toast; `MessageService.clear()` cũng trả mọi khóa.
 *
 * Cấp qua `{ provide: Notifier, useClass: MepNotifier }` trong `provideMepUi()`; cần `mep-notify-host` có mặt đúng một
 * lần ở component gốc `App` (`app.html`, không ở shell) thì toast và hộp thoại mới hiện ra.
 */
@Injectable()
export class MepNotifier extends Notifier {
  private readonly messages = inject(MessageService);
  private readonly confirmations = inject(ConfirmationService);

  /** Khóa của các toast lỗi đang mở (để gộp lỗi trùng). */
  private readonly openErrors = new Set<string>();

  /** Hộp thoại xung đột đang mở (nếu có); một hộp thoại chỉ được đóng một lần. */
  private pending: { settle: (answer: ConflictAnswer) => void } | null = null;

  private readonly questionState = signal<Question | null>(null);
  /** Câu hỏi đang mở, `mep-notify-host` đọc để dựng hộp thoại. */
  readonly question = this.questionState.asReadonly();
  private questionAnswer: ReplaySubject<QuestionAnswer | null> | null = null;

  constructor() {
    super();
    // `ConfirmationService.close()` đóng hộp thoại mà không gọi `reject`: coi như người dùng không chọn tải lại.
    const subscription = this.confirmations.requireConfirmation$.subscribe((confirmation) => {
      if (confirmation === null) {
        this.pending?.settle('cancel');
      }
    });
    const cleared = this.messages.clearObserver.subscribe(() => this.openErrors.clear());
    inject(DestroyRef).onDestroy(() => {
      subscription.unsubscribe();
      cleared.unsubscribe();
    });
  }

  error(notice: ErrorNotice): void {
    const actions = [...(notice.actions ?? [])];
    const dedupeKey =
      actions.length === 0
        ? `${notice.title}
${notice.detail}`
        : undefined;
    if (dedupeKey !== undefined) {
      if (this.openErrors.has(dedupeKey)) {
        return;
      }
      this.openErrors.add(dedupeKey);
    }
    const data: MepToastData = {
      ...(notice.traceId === undefined ? {} : { traceId: notice.traceId }),
      actions,
      ...(dedupeKey === undefined ? {} : { dedupeKey }),
    };
    this.messages.add({ severity: 'error', summary: notice.title, detail: notice.detail, sticky: true, data });
  }

  /** Người dùng đã đóng một toast (`mep-notify-host` gọi): lỗi giống hệt được phép hiện lại. */
  toastClosed(message: ToastMessageOptions): void {
    const key = (message.data as Partial<MepToastData> | null | undefined)?.dedupeKey;
    if (typeof key === 'string') {
      this.openErrors.delete(key);
    }
  }

  info(notice: InfoNotice): void {
    const data: MepToastData = { actions: [] };
    this.messages.add({
      severity: 'info',
      summary: notice.title,
      ...(notice.detail === undefined ? {} : { detail: notice.detail }),
      life: INFO_LIFE_MS,
      data,
    });
  }

  /**
   * Mở hộp thoại ngay khi được gọi (không đợi ai đăng ký) và trả về một luồng phát đúng một giá trị rồi hoàn tất;
   * người đăng ký muộn vẫn nhận giá trị đó. "Tải lại" là `'reload'`; "Giữ bản đang sửa", phím Escape, bấm ra ngoài hay
   * nút đóng đều là `'cancel'` (PrimeNG gọi `reject` cho cả bốn). Mở hộp thoại mới khi một hộp đang mở thì hộp cũ
   * được coi là `'cancel'`, để không có luồng nào treo mãi.
   */
  confirmConflict(notice: { detail: string; traceId?: string }): Observable<ConflictAnswer> {
    this.pending?.settle('cancel');

    const result = new ReplaySubject<ConflictAnswer>(1);
    let answered = false;
    const current = {
      settle: (answer: ConflictAnswer): void => {
        if (answered) {
          return;
        }
        answered = true;
        if (this.pending === current) {
          this.pending = null;
        }
        result.next(answer);
        result.complete();
      },
    };
    this.pending = current;

    const confirmation: ConflictConfirmation = {
      header: 'Dữ liệu đã bị thay đổi',
      message: notice.detail,
      ...(notice.traceId === undefined ? {} : { traceId: notice.traceId }),
      icon: 'pi pi-exclamation-triangle',
      acceptLabel: 'Tải lại',
      rejectLabel: 'Giữ bản đang sửa',
      closeOnEscape: true,
      dismissableMask: true,
      accept: () => current.settle('reload'),
      reject: () => current.settle('cancel'),
    };
    this.confirmations.confirm(confirmation);
    return result.asObservable();
  }

  ask(question: Question): Observable<QuestionAnswer | null> {
    this.answer(null);
    const result = new ReplaySubject<QuestionAnswer | null>(1);
    this.questionAnswer = result;
    this.questionState.set(question);
    return result.asObservable();
  }

  /** Người dùng đã trả lời (`mep-notify-host` gọi). Đóng hộp thoại **trước** khi báo: người nghe có thể hỏi tiếp câu khác. */
  answer(answer: QuestionAnswer | null): void {
    const result = this.questionAnswer;
    this.questionAnswer = null;
    this.questionState.set(null);
    result?.next(answer);
    result?.complete();
  }
}
