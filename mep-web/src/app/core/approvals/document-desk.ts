import { computed, DestroyRef, effect, inject, Injectable, Injector, Signal, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ApiClient, OperationData } from '@api/api-client';
import type { DocumentApproval, DocumentHistoryEntry, JournalEntryDetailView } from '@api/generated';
import type { DocumentStatus } from '@shared/document';
import { Notifier, Question, QuestionAnswer } from '@shared/notify/notifier';
import { catchError, combineLatest, EMPTY, Observable, of, Subject, switchMap } from 'rxjs';
import { MfaGate } from '../session/mfa-gate';
import { SessionStore } from '../session/session.store';
import type { DocumentTransition } from '../state/with-document';
import type { TransitionInput } from '../state/with-record';
import { InboxCount } from './inbox-count';

/** Phần của kho `withDocument` mà bàn làm việc này dùng. */
export interface DeskStore<T, A extends string> {
  doc: Signal<T | null>;
  idle: Signal<boolean>;
  editing: Signal<boolean>;
  transition(action: A, input: Partial<TransitionInput>, onSuccess: () => void): void;
  remove(onSuccess: () => void): void;
}

export interface DeskOptions<T, A extends string> {
  /** Mã loại chứng từ của lõi (`SALES_ORDER`); là hàm khi chỉ biết sau khi tải (một trang cho cả phiếu nhập, xuất, chuyển). */
  type: string | (() => string);
  /** Tên gọi viết thường, dùng trong câu hỏi và thông báo: `đơn bán`. */
  noun: string | (() => string);
  store: DeskStore<T, A>;
  /** `GET …/history` của loại này. */
  history(id: string): Observable<DocumentHistoryEntry[]>;
  /** Bản nháp vừa xóa xong: rời trang. */
  removed(): void;
  /** Câu hỏi riêng khi duyệt: động từ khác ("Xác nhận"), hoặc nói rõ duyệt xong thì chuyện gì xảy ra. */
  approveQuestion?(): Partial<Pick<Question, 'title' | 'message' | 'acceptLabel'>>;
  /** Người duyệt cần ghi gì khi trả về ("Ghi số thực nhận"). */
  returnHint?: string;
}

const textOf = (value: string | (() => string)): string => (typeof value === 'function' ? value() : value);

const REASON = { minLength: 10, required: true } as const;

/** Bút toán của chứng từ trong sổ cái; `failed` là chưa tải được. */
export type DocumentEntries = readonly JournalEntryDetailView[] | 'failed';

/**
 * Bàn làm việc của một trang chứng từ, dùng chung cho mọi loại: trạng thái duyệt (ai đang phải duyệt, tôi duyệt được không, vì sao),
 * lịch sử, và các việc trình, duyệt, trả về, xóa nháp kèm hộp thoại hỏi. Cấp ở **component của trang**, gọi `open` một lần.
 *
 * Nội dung người dùng vừa đọc mới là nội dung được duyệt: giữa lúc hỏi và lúc bấm đồng ý mà chứng từ được tải lại thì không gửi, mời xem
 * lại. Việc duyệt cần hai lớp thì mời xác thực trước khi hỏi; xác thực xong người dùng tự bấm lại.
 */
@Injectable()
export class DocumentDesk<T extends { id: string; status: DocumentStatus }, A extends string = never> {
  private readonly api = inject(ApiClient);
  private readonly notifier = inject(Notifier);
  private readonly mfa = inject(MfaGate);
  private readonly session = inject(SessionStore);
  private readonly inbox = inject(InboxCount);
  private readonly injector = inject(Injector);
  private readonly destroyRef = inject(DestroyRef);

  private readonly options = signal<DeskOptions<T, A | DocumentTransition> | null>(null);
  private readonly approvalState = signal<DocumentApproval | null>(null);
  private readonly historyState = signal<readonly DocumentHistoryEntry[]>([]);
  private readonly failedState = signal(false);
  private readonly entriesState = signal<DocumentEntries | null>(null);
  private readonly loads = new Subject<string | null>();
  private readonly entryLoads = new Subject<string | null>();
  private shownId: string | null = null;

  readonly history = this.historyState.asReadonly();
  /** Không tải được trạng thái duyệt hoặc lịch sử: các nút duyệt không hiện, trang mời thử lại. */
  readonly failed = this.failedState.asReadonly();
  /** Bút toán của chứng từ đã ghi sổ (TK-298); `null` khi chưa ghi sổ, đang tải, hoặc người xem không xem được sổ cái. */
  readonly entries = this.entriesState.asReadonly();
  /** Trạng thái duyệt; `null` khi chứng từ không chờ duyệt hoặc chưa tải xong. */
  readonly approval = computed(() => {
    const approval = this.approvalState();
    return this.doc()?.status === 'PENDING_APPROVAL' && approval?.status === 'PENDING_APPROVAL' ? approval : null;
  });
  /** Bấm được: rảnh, và không đang sửa (duyệt lúc đó là duyệt bản chưa có những gì vừa gõ). */
  readonly ready = computed(() => {
    const store = this.options()?.store;
    return store !== undefined && store.idle() && !store.editing();
  });

  private readonly doc = computed(() => this.options()?.store.doc() ?? null);

  constructor() {
    this.loads
      .pipe(
        switchMap((id) => {
          const options = this.options();
          if (id === null || options === null) {
            return of(null);
          }
          return combineLatest([
            this.api.get<OperationData, { 200: DocumentApproval }>({
              url: '/api/documents/{type}/{id}/approval',
              path: { type: textOf(options.type), id },
            }),
            options.history(id),
          ]).pipe(
            catchError(() => {
              this.failedState.set(true);
              return EMPTY;
            }),
          );
        }),
        takeUntilDestroyed(),
      )
      .subscribe((result) => {
        this.approvalState.set(result?.[0] ?? null);
        this.historyState.set(result?.[1] ?? []);
      });
    this.entryLoads
      .pipe(
        switchMap((id) => {
          const options = this.options();
          if (id === null || options === null) {
            return of(null);
          }
          return this.api
            .get<OperationData, { 200: JournalEntryDetailView[] }>({
              url: '/api/journal-entries/of-document',
              query: { documentType: textOf(options.type), documentId: id },
            })
            .pipe(catchError(() => of('failed' as const)));
        }),
        takeUntilDestroyed(),
      )
      .subscribe((entries) => this.entriesState.set(entries));
  }

  open(options: DeskOptions<T, A | DocumentTransition>): void {
    this.options.set(options);
    effect(
      () => {
        const id = this.doc()?.id ?? null;
        untracked(() => {
          if (id !== this.shownId) {
            this.forget();
            this.historyState.set([]);
            this.entriesState.set(null);
            this.shownId = id;
          }
          this.reload();
        });
      },
      { injector: this.injector },
    );
  }

  reload(): void {
    this.failedState.set(false);
    this.loads.next(this.doc()?.id ?? null);
    this.reloadEntries();
  }

  reloadEntries(): void {
    const doc = this.doc();
    const shown = doc?.status === 'POSTED' && this.session.canEverywhere('accounting.journal:read');
    this.entryLoads.next(shown ? doc.id : null);
  }

  submit(): void {
    const { noun } = this.require();
    this.askThen({ title: `Gửi duyệt ${noun}?`, acceptLabel: 'Gửi duyệt', comment: { label: 'Ý kiến' } }, (answer) =>
      this.send('submit', { comment: answer.comment }, `Đã gửi duyệt ${noun}`),
    );
  }

  async approve(): Promise<void> {
    if (!(await this.confirmIdentity())) {
      return;
    }
    const { noun, approveQuestion } = this.require();
    const question: Question = {
      title: `Duyệt ${noun}?`,
      acceptLabel: 'Duyệt',
      ...approveQuestion?.(),
      comment: { label: 'Ý kiến' },
    };
    this.askThen(question, (answer) =>
      this.send('approve', { comment: answer.comment }, `Đã ${question.acceptLabel.toLowerCase()} ${noun}`),
    );
  }

  /** Giám đốc duyệt dù vướng tách nhiệm (ADR 0022); lý do được ghi lại và nằm ở báo cáo ngoại lệ. */
  async approveByException(): Promise<void> {
    if (!(await this.confirmIdentity())) {
      return;
    }
    const { noun } = this.require();
    this.askThen(
      {
        title: `Duyệt ${noun} bằng ngoại lệ?`,
        message: 'Bạn đã tham gia lập chứng từ này. Việc duyệt được ghi vào danh sách ngoại lệ kèm lý do của bạn.',
        acceptLabel: 'Duyệt bằng ngoại lệ',
        danger: true,
        comment: { label: 'Lý do dùng ngoại lệ', ...REASON },
      },
      (answer) => this.send('approve', { exceptionReason: answer.comment }, `Đã duyệt ${noun} bằng ngoại lệ`),
    );
  }

  /** Người trả về vẫn duyệt được ở lượt sau, miễn là không tự sửa nội dung (ADR 0022, TK-258). */
  returnToDraft(): void {
    const { noun, returnHint } = this.require();
    this.askThen(
      {
        title: `Trả ${noun} về nháp?`,
        message: `Người lập sẽ thấy ý kiến của bạn, sửa rồi gửi duyệt lại.${returnHint === undefined ? '' : ` ${returnHint}`}`,
        acceptLabel: 'Trả về',
        comment: { label: 'Cần sửa gì', required: true },
      },
      (answer) => this.send('returnToDraft', { comment: answer.comment }, `Đã trả ${noun} về nháp`),
    );
  }

  remove(): void {
    const { noun, store, removed } = this.require();
    this.askThen(
      {
        title: `Xóa bản nháp ${noun}?`,
        message: 'Bản nháp chưa có số nên xóa hẳn, không lấy lại được.',
        acceptLabel: 'Xóa nháp',
        danger: true,
      },
      () =>
        store.remove(() => {
          this.notifier.info({ title: `Đã xóa bản nháp ${noun}` });
          removed();
        }),
    );
  }

  /** Một thao tác riêng của loại chứng từ (đóng đơn): hỏi, rồi gửi với ý kiến vừa nhập. */
  run(action: A, question: Question, done: string): void {
    this.askThen(question, (answer) => this.send(action, { comment: answer.comment }, done));
  }

  private send(action: A | DocumentTransition, input: Partial<TransitionInput>, done: string): void {
    this.require().store.transition(action, input, () => {
      // Trạng thái duyệt cũ nói về cấp vừa xong: bỏ ngay, bản mới đang được tải.
      this.forget();
      this.notifier.info({ title: done });
      this.inbox.refresh();
    });
  }

  private askThen(question: Question, run: (answer: QuestionAnswer) => void): void {
    const seen = this.doc();
    this.notifier
      .ask(question)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((answer) => {
        if (answer === null || !this.ready()) {
          return;
        }
        if (this.doc() !== seen) {
          this.notifier.info({
            title: 'Chứng từ vừa được cập nhật',
            detail: 'Hãy xem lại nội dung mới trên trang rồi bấm lại.',
          });
          return;
        }
        run(answer);
      });
  }

  private confirmIdentity(): Promise<boolean> {
    return this.approval()?.mfaRequired === true ? this.mfa.require() : Promise.resolve(true);
  }

  private forget(): void {
    this.approvalState.set(null);
  }

  private require(): DeskOptions<T, A | DocumentTransition> & { noun: string } {
    const options = this.options();
    if (options === null) {
      throw new Error('DocumentDesk chưa được gọi open().');
    }
    return { ...options, noun: textOf(options.noun) };
  }
}
