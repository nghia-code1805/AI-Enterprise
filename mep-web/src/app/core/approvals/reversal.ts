import type { Signal } from '@angular/core';
import type { Router } from '@angular/router';
import { askThen } from '@shared/notify/ask-then';
import type { Notifier } from '@shared/notify/notifier';
import type { TransitionInput } from '../state/with-record';

/** Phần của kho `withDocument` cần cho việc lập phiếu đảo; `reverse` trả về **phiếu đảo** vừa lập. */
interface ReversibleStore {
  doc: Signal<{ id: string } | null>;
  transition(
    action: 'reverse',
    input: Partial<TransitionInput>,
    onSuccess: (result: { body: { id: string } }) => void,
  ): void;
}

/**
 * Hỏi lý do rồi lập phiếu đảo nháp của chứng từ đang mở, và chuyển sang trang của phiếu đảo. `effect` nói phiếu đảo làm gì; `path` là đường
 * dẫn danh sách của loại này.
 */
export function askReversal(options: {
  notifier: Notifier;
  router: Router;
  store: ReversibleStore;
  ready: () => boolean;
  noun: string;
  path: string;
  effect: string;
}): void {
  const { notifier, router, store, ready, noun, path, effect } = options;
  askThen(
    notifier,
    {
      title: `Lập phiếu đảo cho ${noun}?`,
      message: `${effect} Phiếu đảo ghi ngày hôm nay, là bản nháp mới: phải gửi duyệt và được duyệt mới có hiệu lực.`,
      acceptLabel: 'Lập phiếu đảo',
      comment: { label: 'Lý do', required: true, minLength: 10 },
    },
    store.doc,
    ready,
    ({ comment }) =>
      store.transition('reverse', { comment }, ({ body }) => {
        notifier.info({ title: 'Đã lập phiếu đảo', detail: 'Xem lại rồi gửi duyệt.' });
        void router.navigate([path, body.id]);
      }),
  );
}
