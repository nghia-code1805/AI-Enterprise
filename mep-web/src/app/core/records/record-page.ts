import {
  computed,
  DestroyRef,
  Directive,
  effect,
  ElementRef,
  inject,
  Injector,
  input,
  Signal,
  signal,
  untracked,
} from '@angular/core';
import { FormGroup } from '@angular/forms';
import { Router } from '@angular/router';
import type { MasterStatus } from '@api/generated';
import type { ApiError } from '../errors';
import { focusFirstError, showFormErrors, TracksUnsavedChanges, UnsavedChanges } from '../forms';
import { SessionStore } from '../session';
import { Notifier, Question } from '@shared/notify/notifier';
import { Observable, of } from 'rxjs';
import { askThen } from '@shared/notify/ask-then';

/** Bản ghi danh mục không có bước duyệt. */
export interface MasterView {
  id: string;
  code: string;
  name: string;
  status: MasterStatus;
}

/** Phần của kho `withRecord` mà trang này cần. */
export interface MasterRecordStore<V, N, U> {
  readonly doc: Signal<V | null>;
  readonly error: Signal<ApiError | null>;
  readonly saving: Signal<boolean>;
  readonly idle: Signal<boolean>;
  load(id: string): void;
  reload(): void;
  create(input: N, onSuccess?: (result: { body: V }) => void): void;
  save(change: U, onSuccess?: () => void): void;
  beginEdit(): void;
  endEdit(): void;
}

export interface MasterRecordMeta {
  /** Tên loại bản ghi, viết thường: "đơn vị tính". */
  noun: string;
  /** Địa chỉ trang danh sách (có thể kèm `?tab=`) và tên của nó. */
  list: string;
  listLabel: string;
  /** Đường dẫn của trang chi tiết, chưa có `/<id>`. */
  path: string;
  /** Phần đầu của mã quyền: `masterdata.uom`. */
  permission: string;
  /** Lập xong thì về danh sách hay mở trang chi tiết để khai tiếp. */
  afterCreate: 'list' | 'detail';
  /** Hậu quả của việc ngừng dùng, hiện ở hộp thoại hỏi. */
  deactivateMessage: string;
}

const FIELD_OF_CODE = {
  'MEP-MD-CODE-TAKEN': 'code',
  'MEP-FIN-CODE-TAKEN': 'code',
  'MEP-MD-PARENT-INVALID': 'parentId',
  'MEP-ACC-CODE-TAKEN': 'code',
  'MEP-ACC-PARENT-INVALID': 'under',
  'MEP-ACC-ACCOUNT-HAS-ENTRIES': 'under',
  'MEP-ACC-REPORT-TAG-INVALID': 'reportTag',
};

/**
 * Nền của trang lập mới (`id` trống) và trang chi tiết của một danh mục không có bước duyệt: tải, sửa có `If-Match`, lỗi vào đúng ô, hỏi
 * trước khi bỏ thay đổi, ngừng dùng và dùng lại. Lớp con khai `store`, `meta`, `form` và ba phép chuyển đổi; khung hình là
 * `mep-record-frame`. Component phải cấp `UnsavedChanges` và kho của nó.
 */
@Directive()
export abstract class MasterRecordPage<
  V extends MasterView,
  N,
  U extends { status: MasterStatus },
> implements TracksUnsavedChanges {
  /** Từ đường dẫn `:id`; trang lập mới không có. */
  readonly id = input<string>();

  readonly unsaved = inject(UnsavedChanges);
  protected readonly session = inject(SessionStore);
  protected readonly notifier = inject(Notifier);
  protected readonly router = inject(Router);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly injector = inject(Injector);

  abstract readonly store: MasterRecordStore<V, N, U>;
  abstract readonly form: FormGroup;
  abstract readonly meta: Signal<MasterRecordMeta>;

  /** Chép bản ghi vào form. */
  protected abstract fill(record: V): void;
  /** Thân của `POST` từ form đã hợp lệ. */
  protected abstract toCreate(): N;
  /** Thân của `PUT` từ form đã hợp lệ, trừ trạng thái (nút riêng). */
  protected abstract toUpdate(): Omit<U, 'status'>;
  /** Thân của `PUT` giữ nguyên bản ghi, để chỉ đổi trạng thái. */
  protected abstract unchanged(record: V): Omit<U, 'status'>;

  readonly creating = computed(() => this.id() === undefined);
  readonly editing = signal(false);
  readonly formOpen = computed(() => this.creating() || this.editing());
  readonly canUpdate = computed(() => this.session.can(`${this.meta().permission}:update`));

  constructor() {
    this.unsaved.track(() => this.form.dirty, inject(DestroyRef));
    effect(() => {
      const id = this.id();
      untracked(() => {
        this.editing.set(false);
        if (id !== undefined) {
          this.store.load(id);
        }
      });
    });
    // Trong lúc sửa bản ghi chỉ đổi khi người dùng chọn tải lại (xem `withRecord`), nên chép lại là đúng.
    effect(() => {
      const record = this.store.doc();
      if (record !== null && this.editing()) {
        untracked(() => this.fill(record));
      }
    });
    effect(() => {
      const error = this.store.error();
      if (error !== null && untracked(this.formOpen)) {
        showFormErrors(this.form, error, FIELD_OF_CODE);
        focusFirstError(this.host, this.injector);
      }
    });
  }

  startEditing(): void {
    this.store.beginEdit();
    this.editing.set(true);
  }

  async cancel(): Promise<void> {
    if (this.creating()) {
      this.toList();
    } else if (await this.unsaved.confirmDiscard()) {
      this.closeForm();
    }
  }

  submit(): void {
    if (this.store.saving()) {
      return;
    }
    // Lỗi của lần gửi trước không chặn lần này: nó có thể nằm ở ô không hiện, hoặc đã hết vì dữ liệu ở lõi vừa đổi.
    for (const control of Object.values(this.form.controls)) {
      control.updateValueAndValidity({ emitEvent: false });
    }
    this.form.markAllAsTouched();
    if (this.form.invalid) {
      focusFirstError(this.host, this.injector);
      return;
    }
    this.confirmSave().subscribe((agreed) => {
      if (agreed && !this.store.saving()) {
        this.send();
      }
    });
  }

  /** Câu hỏi thêm trước khi lưu; mặc định không hỏi. */
  protected confirmSave(): Observable<boolean> {
    return of(true);
  }

  setStatus(status: MasterStatus): void {
    const seen = this.store.doc();
    if (seen === null) {
      return;
    }
    const { noun, deactivateMessage } = this.meta();
    const question: Question =
      status === 'INACTIVE'
        ? { title: `Ngừng dùng ${noun}?`, message: deactivateMessage, acceptLabel: 'Ngừng dùng' }
        : { title: `Dùng lại ${noun}?`, acceptLabel: 'Dùng lại' };
    askThen(
      this.notifier,
      question,
      this.store.doc,
      () => this.store.idle() && !this.editing(),
      () => {
        this.store.save({ ...this.unchanged(seen), status } as U, () =>
          this.notifier.info({ title: status === 'INACTIVE' ? `Đã ngừng dùng ${noun}` : `Đã dùng lại ${noun}` }),
        );
      },
    );
  }

  /** Đổi thẻ; thẻ `info` là mặc định nên không ghi lên địa chỉ trang. */
  async openTab(key: string): Promise<void> {
    if (!(await this.unsaved.confirmDiscard())) {
      return;
    }
    this.closeForm();
    void this.router.navigate([], {
      queryParams: { tab: key === 'info' ? null : key },
      queryParamsHandling: 'merge',
      replaceUrl: true,
    });
  }

  /** Đóng form mà không hỏi; bỏ những gì đang gõ. */
  closeForm(): void {
    if (this.editing()) {
      this.form.reset();
      this.editing.set(false);
      this.store.endEdit();
    }
  }

  private send(): void {
    const { noun, afterCreate, path } = this.meta();
    if (this.creating()) {
      this.store.create(this.toCreate(), ({ body }) => {
        this.form.markAsPristine();
        this.notifier.info({ title: `Đã lưu ${noun}`, detail: `${body.code} · ${body.name}` });
        if (afterCreate === 'list') {
          this.toList();
        } else {
          // Thay địa chỉ: bấm Lùi từ trang chi tiết thì về danh sách, không về form trống.
          void this.router.navigateByUrl(`${path}/${body.id}`, { replaceUrl: true });
        }
      });
      return;
    }
    const record = this.store.doc();
    if (record !== null) {
      this.store.save({ ...this.toUpdate(), status: record.status } as U, () => {
        this.closeForm();
        this.notifier.info({ title: 'Đã lưu' });
      });
    }
  }

  private toList(): void {
    void this.router.navigateByUrl(this.meta().list);
  }
}
