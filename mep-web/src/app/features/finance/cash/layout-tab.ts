import { Directive, effect, inject, input, Signal, signal, untracked } from '@angular/core';
import type { ApiError } from '@core/errors';
import { EntryForm, UnsavedChanges } from '@core/forms';
import { Notifier } from '@shared/notify/notifier';

/** Phần của kho `withRecord` mà thẻ dùng. */
export interface LayoutStore<T, C> {
  doc: Signal<T | null>;
  error: Signal<ApiError | null>;
  saving: Signal<boolean>;
  idle: Signal<boolean>;
  load(id: string): void;
  reload(): void;
  save(change: C, onSuccess?: () => void): void;
  beginEdit(): void;
  endEdit(): void;
}

/**
 * Nền của thẻ khai một mẫu tệp của quỹ: một form khóa lúc xem, mở ra khi bấm Sửa, lưu có `If-Match`. Lớp con khai kho, form, cách đổ dữ liệu
 * vào form và ngược lại.
 */
@Directive()
export abstract class LayoutTab<T extends { id: string; declared: boolean }, C> extends EntryForm {
  readonly accountId = input.required<string>();
  readonly canUpdate = input.required<boolean>();

  protected abstract readonly store: LayoutStore<T, C>;
  protected abstract fill(layout: T): void;
  protected abstract toBody(): C;

  private readonly unsaved = inject(UnsavedChanges);
  private readonly notifier = inject(Notifier);
  protected readonly editing = signal(false);

  constructor() {
    super();
    effect(() => {
      const id = this.accountId();
      untracked(() => {
        this.editing.set(false);
        this.store.load(id);
      });
    });
    effect(() => {
      const layout = this.store.doc();
      const editing = this.editing();
      untracked(() => {
        if (layout !== null) {
          this.fill(layout);
        }
        if (editing) {
          this.form.enable({ emitEvent: false });
        } else {
          this.form.disable({ emitEvent: false });
        }
      });
    });
    effect(() => {
      const error = this.store.error();
      if (error !== null && untracked(this.editing)) {
        untracked(() => this.showErrors(error));
      }
    });
  }

  protected edit(): void {
    this.store.beginEdit();
    this.editing.set(true);
  }

  protected async cancel(): Promise<void> {
    if (await this.unsaved.confirmDiscard()) {
      this.close();
    }
  }

  protected save(): void {
    if (this.store.saving() || !this.complete()) {
      return;
    }
    this.store.save(this.toBody(), () => {
      this.markSaved();
      this.close();
      this.notifier.info({ title: 'Đã lưu mẫu tệp' });
    });
  }

  private close(): void {
    this.form.markAsPristine();
    this.editing.set(false);
    this.store.endEdit();
  }
}
