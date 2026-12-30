import type { Signal } from '@angular/core';
import type { Notifier, Question, QuestionAnswer } from './notifier';

/**
 * Hỏi rồi làm, trên đúng bản người dùng vừa đọc: bản ghi đổi trong lúc hộp thoại còn mở thì không gửi mà mời xem lại. `ready` sai lúc
 * bấm đồng ý (đang lưu, vừa mở form) thì cũng bỏ.
 */
export function askThen(
  notifier: Notifier,
  question: Question,
  record: Signal<unknown>,
  ready: () => boolean,
  run: (answer: QuestionAnswer) => void,
): void {
  const seen = record();
  notifier.ask(question).subscribe((answer) => {
    if (answer === null || !ready()) {
      return;
    }
    if (record() !== seen) {
      notifier.info({ title: 'Thông tin vừa được cập nhật', detail: 'Hãy xem lại trên trang rồi bấm lại.' });
      return;
    }
    run(answer);
  });
}
