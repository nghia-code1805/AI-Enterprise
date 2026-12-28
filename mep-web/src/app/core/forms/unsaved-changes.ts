import { DestroyRef, DOCUMENT, inject, Injectable } from '@angular/core';
import type { CanDeactivateFn } from '@angular/router';
import { Notifier } from '@shared/notify/notifier';
import { firstValueFrom, map } from 'rxjs';

/**
 * Biết trang đang mở có gì chưa lưu, và hỏi trước khi bỏ. Cấp ở **component của trang** (`providers: [UnsavedChanges]`) và để ở thuộc
 * tính công khai `unsaved` cho `unsavedChangesGuard`; từng form (kể cả form trong thẻ con) gọi `track` để góp phần của mình.
 *
 * Đóng tab hay tải lại trang thì trình duyệt tự hỏi bằng câu chữ của nó, ứng dụng không đổi được.
 */
@Injectable()
export class UnsavedChanges {
  private readonly checks = new Set<() => boolean>();
  private readonly notifier = inject(Notifier);

  constructor() {
    const view = inject(DOCUMENT).defaultView;
    const warn = (event: BeforeUnloadEvent): void => {
      if (this.dirty()) {
        event.preventDefault();
      }
    };
    view?.addEventListener('beforeunload', warn);
    inject(DestroyRef).onDestroy(() => view?.removeEventListener('beforeunload', warn));
  }

  /** Góp một phép kiểm; tự gỡ khi `owner` (thường là component chứa form) bị hủy. */
  track(isDirty: () => boolean, owner: DestroyRef): void {
    this.checks.add(isDirty);
    owner.onDestroy(() => this.checks.delete(isDirty));
  }

  dirty(): boolean {
    return Array.from(this.checks).some((check) => check());
  }

  /** Bỏ được thì `true`: không có gì chưa lưu, hoặc người dùng đồng ý bỏ. */
  confirmDiscard(): Promise<boolean> {
    if (!this.dirty()) {
      return Promise.resolve(true);
    }
    return firstValueFrom(
      this.notifier
        .ask({
          title: 'Bỏ thay đổi chưa lưu?',
          message: 'Những gì vừa nhập chưa được lưu và sẽ mất.',
          acceptLabel: 'Bỏ thay đổi',
          rejectLabel: 'Ở lại',
          danger: true,
        })
        .pipe(map((answer) => answer !== null)),
    );
  }
}

/** Trang có `unsaved` để `unsavedChangesGuard` hỏi. */
export interface TracksUnsavedChanges {
  readonly unsaved: UnsavedChanges;
}

/** Chặn rời trang khi còn thay đổi chưa lưu: `canDeactivate: [unsavedChangesGuard]`. */
export const unsavedChangesGuard: CanDeactivateFn<TracksUnsavedChanges> = (page) => page.unsaved.confirmDiscard();
