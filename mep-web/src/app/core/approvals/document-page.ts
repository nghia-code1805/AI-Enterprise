import { computed, Directive, effect, inject, input, signal, Signal, untracked } from '@angular/core';
import { Router } from '@angular/router';
import type { DocumentStatus } from '@shared/document';
import { Notifier } from '@shared/notify/notifier';
import { TracksUnsavedChanges, UnsavedChanges } from '../forms';
import { SessionStore } from '../session';
import { DeskOptions, DeskStore, DocumentDesk } from './document-desk';

/** Phần của kho `withDocument` mà nền trang dùng. */
export interface PageStore<T, C, A extends string> extends DeskStore<T, A> {
  load(id: string): void;
  beginEdit(): void;
  endEdit(): void;
  save(changes: C, onSuccess: () => void): void;
}

/**
 * Nền của trang một chứng từ (`:id`): tải theo đường dẫn, mở và đóng form sửa, lưu nháp, hỏi khi bỏ thay đổi, và quyền của ba nút duyệt.
 * Lớp con khai kho và form, gọi `openDesk` ở constructor, và cấp `DocumentDesk`, `UnsavedChanges` cùng kho ở `providers`. Phần hiển thị
 * chung nằm ở `mep-document-frame`.
 */
@Directive()
export abstract class DocumentPage<
  T extends { id: string; status: DocumentStatus },
  C,
  A extends string = never,
> implements TracksUnsavedChanges {
  /** Từ đường dẫn `:id`. */
  readonly id = input.required<string>();

  readonly unsaved = inject(UnsavedChanges);
  protected readonly desk = inject<DocumentDesk<T, A>>(DocumentDesk);
  protected readonly session = inject(SessionStore);
  protected readonly notifier = inject(Notifier);
  protected readonly router = inject(Router);

  protected abstract readonly store: PageStore<T, C, A | 'submit' | 'approve' | 'returnToDraft'>;
  protected abstract readonly form: Signal<{ markSaved(): void } | undefined>;

  protected readonly editing = signal(false);
  /** Ba nút duyệt theo câu trả lời của lõi. */
  protected readonly approvalCan = computed(() => {
    const approval = this.desk.approval();
    return {
      approve: approval?.canApprove === true,
      approveByException: approval?.canApprove === false && approval.exceptionAllowed,
      returnToDraft: approval?.canReturn === true,
    };
  });

  constructor() {
    effect(() => {
      const id = this.id();
      untracked(() => {
        this.editing.set(false);
        this.store.load(id);
      });
    });
  }

  /** `list` là đường dẫn của danh sách, nơi về sau khi xóa bản nháp. */
  protected openDesk({
    list,
    ...options
  }: Omit<DeskOptions<T, A | 'submit' | 'approve' | 'returnToDraft'>, 'store' | 'removed'> & { list: string }): void {
    this.desk.open({ ...options, store: this.store, removed: () => void this.router.navigate([list]) });
  }

  protected startEditing(): void {
    this.store.beginEdit();
    this.editing.set(true);
  }

  protected async stopEditing(): Promise<void> {
    if (await this.unsaved.confirmDiscard()) {
      this.closeForm();
    }
  }

  protected save(changes: C): void {
    this.store.save(changes, () => {
      this.form()?.markSaved();
      this.closeForm();
      this.notifier.info({ title: 'Đã lưu nháp' });
    });
  }

  protected closeForm(): void {
    this.editing.set(false);
    this.store.endEdit();
  }
}
