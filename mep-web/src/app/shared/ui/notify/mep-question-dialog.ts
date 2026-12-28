import {
  afterRenderEffect,
  ChangeDetectionStrategy,
  Component,
  computed,
  ElementRef,
  input,
  linkedSignal,
  output,
  viewChild,
} from '@angular/core';
import type { Question, QuestionAnswer } from '@shared/notify/notifier';

const DEFAULT_MAX_LENGTH = 500;

/** Vì sao ý kiến chưa dùng được, hoặc `null` khi dùng được. */
function problemOf(question: Question, comment: string): string | null {
  const rule = question.comment;
  if (rule === undefined) {
    return null;
  }
  const length = comment.trim().length;
  if (length === 0) {
    return rule.required === true ? 'Bắt buộc nhập' : null;
  }
  const min = rule.minLength ?? 1;
  const max = rule.maxLength ?? DEFAULT_MAX_LENGTH;
  if (length < min) {
    return `Nhập ít nhất ${String(min)} ký tự`;
  }
  return length > max ? `Nhập tối đa ${String(max)} ký tự` : null;
}

/**
 * Hộp thoại hỏi trước khi làm một việc, có thể kèm ô ý kiến (`Notifier.ask`). Chỉ `mep-notify-host` dùng.
 *
 * Dùng phần tử `<dialog>` của trình duyệt: giữ focus bên trong, `Esc` để đóng và trả focus về nút vừa bấm đều có sẵn, và không
 * thêm mã vào gói đầu. Mở ra thì con trỏ ở ô ý kiến; không có ô ý kiến thì ở nút đồng ý, riêng việc không lấy lại được thì ở nút
 * quay lại. Ý kiến sai thì bấm đồng ý sẽ hiện lý do chứ không khóa nút: nút bị khóa không nói được vì sao.
 */
@Component({
  selector: 'mep-question-dialog',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <dialog #dialog class="mep-question" aria-labelledby="mep-question-title" (cancel)="onEscape($event)">
      @if (question(); as q) {
        <form novalidate (submit)="accept($event, q)">
          <h2 id="mep-question-title">{{ q.title }}</h2>
          @if (q.message) {
            <p class="mep-question-message">{{ q.message }}</p>
          }
          @if (q.comment; as rule) {
            <label for="mep-question-comment">
              {{ rule.label }}
              @if (!rule.required) {
                <span class="mep-question-optional">(không bắt buộc)</span>
              }
            </label>
            <textarea
              id="mep-question-comment"
              class="mep-input"
              rows="4"
              [value]="comment()"
              [attr.aria-required]="rule.required === true"
              [attr.aria-invalid]="shownProblem() !== null"
              [attr.aria-describedby]="shownProblem() === null ? null : 'mep-question-problem'"
              (input)="onInput($event)"
            ></textarea>
            @if (shownProblem(); as problem) {
              <div id="mep-question-problem" class="mep-question-problem" role="alert">{{ problem }}</div>
            }
          }
          <div class="mep-question-actions">
            <button type="button" class="mep-button mep-button-secondary" data-role="reject" (click)="reject()">
              {{ q.rejectLabel ?? 'Quay lại' }}
            </button>
            <button type="submit" class="mep-button" [class.mep-button-danger]="q.danger" data-role="accept">
              {{ q.acceptLabel }}
            </button>
          </div>
        </form>
      }
    </dialog>
  `,
  styles: `
    .mep-question {
      width: min(32rem, calc(100vw - 2rem));
      padding: 1.25rem;
      border: 1px solid var(--p-content-border-color, #e2e8f0);
      border-radius: var(--p-content-border-radius, 6px);
      color: inherit;
    }
    .mep-question::backdrop {
      background: rgb(0 0 0 / 40%);
    }
    h2 {
      margin: 0 0 0.75rem;
      font-size: 1.125rem;
    }
    .mep-question-message {
      white-space: pre-line;
      overflow-wrap: anywhere;
    }
    label {
      display: block;
      margin-bottom: 0.25rem;
    }
    .mep-question-optional {
      color: var(--p-text-muted-color, #64748b);
    }
    .mep-question-problem {
      color: var(--p-red-600, #dc2626);
      font-size: 0.875rem;
      margin-top: 0.25rem;
    }
    .mep-question-actions {
      display: flex;
      justify-content: flex-end;
      gap: 0.5rem;
      margin-top: 1.25rem;
    }
  `,
})
export class MepQuestionDialog {
  /** Câu hỏi đang mở; `null` là đóng. */
  readonly question = input<Question | null>(null);
  /** Câu trả lời; `null` là quay lại. */
  readonly answered = output<QuestionAnswer | null>();

  protected readonly comment = linkedSignal({ source: this.question, computation: () => '' });
  private readonly tried = linkedSignal({ source: this.question, computation: () => false });
  protected readonly shownProblem = computed(() => {
    const question = this.question();
    return question !== null && this.tried() ? problemOf(question, this.comment()) : null;
  });

  private readonly dialog = viewChild.required<ElementRef<HTMLDialogElement>>('dialog');

  constructor() {
    afterRenderEffect(() => {
      const question = this.question();
      const dialog = this.dialog().nativeElement;
      if (question === null) {
        if (dialog.open) {
          dialog.close();
        }
        return;
      }
      if (!dialog.open) {
        dialog.showModal();
      }
      const target =
        question.comment === undefined ? `[data-role=${question.danger ? 'reject' : 'accept'}]` : 'textarea';
      dialog.querySelector<HTMLElement>(target)?.focus();
    });
  }

  protected onInput(event: Event): void {
    this.comment.set((event.target as HTMLTextAreaElement).value);
  }

  protected accept(event: Event, question: Question): void {
    event.preventDefault();
    this.tried.set(true);
    if (problemOf(question, this.comment()) !== null) {
      this.dialog().nativeElement.querySelector('textarea')?.focus();
      return;
    }
    const comment = this.comment().trim();
    this.answered.emit({ comment: comment === '' ? null : comment });
  }

  protected reject(): void {
    this.answered.emit(null);
  }

  /** `Esc`: tự đóng qua đầu vào `question`, để trạng thái của `Notifier` và hộp thoại không lệch nhau. */
  protected onEscape(event: Event): void {
    event.preventDefault();
    this.reject();
  }
}
