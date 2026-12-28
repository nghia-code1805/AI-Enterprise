import { computed, Directive, effect, inject, input, Signal, signal, untracked } from '@angular/core';
import { Router } from '@angular/router';
import type { ApiError } from '@core/errors';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { SessionStore } from '@core/session';
import { Notifier, Question } from '@shared/notify/notifier';
import type { MepTab } from '@ui';
import { askThen } from '@shared/notify/ask-then';
import { PARTNER, PartnerMeta, PartnerView } from './partner';
import type { PartnerFormValue } from './partner-form';

export type PartnerAction = 'approve' | 'cancel' | 'deactivate' | 'reactivate';

/** Phần của kho `withRecord` mà trang này cần. */
export interface PartnerRecordStore<V> {
  readonly doc: Signal<V | null>;
  readonly error: Signal<ApiError | null>;
  readonly saving: Signal<boolean>;
  readonly idle: Signal<boolean>;
  load(id: string): void;
  reload(): void;
  transition(action: PartnerAction, options: object, onSuccess?: () => void): void;
  beginEdit(): void;
  endEdit(): void;
}

const questionsOf = ({ noun, approveMessage, deactivateMessage }: PartnerMeta): Record<PartnerAction, Question> => ({
  approve: { title: `Duyệt ${noun}?`, message: approveMessage, acceptLabel: 'Duyệt' },
  cancel: {
    title: `Hủy ${noun} chờ duyệt?`,
    message: `Mã và mã số thuế được dùng lại cho ${noun} khác. Việc này không lấy lại được.`,
    acceptLabel: `Hủy ${noun}`,
    danger: true,
  },
  deactivate: { title: `Ngừng dùng ${noun}?`, message: deactivateMessage, acceptLabel: 'Ngừng dùng' },
  reactivate: { title: `Dùng lại ${noun}?`, acceptLabel: 'Dùng lại' },
});

const DONE: Readonly<Record<PartnerAction, string>> = {
  approve: 'Đã duyệt',
  cancel: 'Đã hủy',
  deactivate: 'Đã ngừng dùng',
  reactivate: 'Đã dùng lại',
};

/**
 * Nền của trang thêm mới (`id` trống) và trang chi tiết của khách hàng, nhà cung cấp: danh mục có người khác duyệt. Lớp con khai kho,
 * cách ghi và thẻ riêng; khung hình là `mep-partner-frame`. Component phải cấp `PARTNER`, `UnsavedChanges` và kho của nó.
 */
@Directive()
export abstract class PartnerPage<V extends PartnerView = PartnerView> implements TracksUnsavedChanges {
  /** Từ đường dẫn `:id`; trang thêm mới không có. */
  readonly id = input<string>();
  /** Từ `?tab=`. */
  readonly tab = input<string>();

  readonly unsaved = inject(UnsavedChanges);
  readonly meta = inject(PARTNER);
  protected readonly session = inject(SessionStore);
  private readonly notifier = inject(Notifier);
  private readonly router = inject(Router);

  abstract readonly store: PartnerRecordStore<V>;

  /** Gửi `POST` thêm mới. */
  protected abstract create(value: PartnerFormValue, done: (added: V) => void): void;
  /** Gửi `PUT` thông tin chung. */
  protected abstract update(value: PartnerFormValue, done: () => void): void;
  /** Thẻ riêng của loại này, đứng ngay sau "Thông tin chung". */
  protected ownTabs(): MepTab[] {
    return [];
  }

  readonly creating = computed(() => this.id() === undefined);
  readonly editing = signal(false);
  /** Đang sửa thì các nút ở đầu trang tắt: duyệt lúc này là duyệt bản chưa có những gì vừa gõ. */
  readonly ready = computed(() => this.store.idle() && !this.editing());

  /** Lõi không cho người tạo hay người đã sửa bản nháp duyệt (ADR 0028); ở đây biết được người tạo và người sửa cuối. */
  readonly blockedReason = computed(() => {
    const partner = this.store.doc();
    if (partner?.status !== 'DRAFT' || !this.may('approve')) {
      return null;
    }
    const me = this.session.me()?.userId ?? null;
    return me !== null && (partner.createdBy === me || partner.updatedBy === me)
      ? `Bạn đã tạo hoặc sửa ${this.meta.noun} này nên cần một người khác duyệt.`
      : null;
  });

  readonly can = computed(() => {
    const status = this.store.doc()?.status;
    const update = this.may('update');
    return {
      edit: update && status !== 'CANCELLED',
      approve: status === 'DRAFT' && this.may('approve') && this.blockedReason() === null,
      cancel: status === 'DRAFT' && this.may('cancel'),
      deactivate: update && status === 'ACTIVE',
      reactivate: update && status === 'INACTIVE',
    };
  });

  readonly tabs = computed<MepTab[]>(() => {
    const status = this.store.doc()?.status;
    const approved = status === 'ACTIVE' || status === 'INACTIVE';
    return [
      { key: 'info', label: 'Thông tin chung' },
      ...this.ownTabs(),
      ...(approved && (this.may('update') || this.may('approve'))
        ? [{ key: 'identity', label: 'Đổi tên, mã số thuế' }]
        : []),
      ...(this.session.can(`${this.meta.bankPermission}:read`) ? [{ key: 'bank', label: 'Tài khoản ngân hàng' }] : []),
    ];
  });
  /** Thẻ trên địa chỉ trang mà người dùng không mở được thì về thẻ đầu. */
  readonly active = computed(() => this.tabs().find((tab) => tab.key === this.tab())?.key ?? 'info');

  constructor() {
    effect(() => {
      const id = this.id();
      untracked(() => {
        this.editing.set(false);
        if (id !== undefined) {
          this.store.load(id);
        }
      });
    });
  }

  async open(key: string): Promise<void> {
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

  startEditing(): void {
    this.store.beginEdit();
    this.editing.set(true);
  }

  async cancelForm(): Promise<void> {
    if (this.creating()) {
      void this.router.navigateByUrl(this.meta.path);
    } else if (await this.unsaved.confirmDiscard()) {
      this.closeForm();
    }
  }

  /** `saved` chạy ngay khi lõi đã nhận, trước khi chuyển trang: form phải thôi báo "chưa lưu". */
  submit(value: PartnerFormValue, saved: () => void): void {
    if (this.creating()) {
      this.create(value, ({ id, code }) => {
        saved();
        this.notifier.info({ title: `Đã lưu ${this.meta.noun}`, detail: `${code} đang chờ duyệt.` });
        // Thay địa chỉ: bấm Lùi từ trang chi tiết thì về danh sách, không về form trống.
        void this.router.navigate([this.meta.path, id], { replaceUrl: true });
      });
    } else {
      this.update(value, () => {
        saved();
        this.closeForm();
        this.notifier.info({ title: 'Đã lưu' });
      });
    }
  }

  act(action: PartnerAction): void {
    askThen(this.notifier, questionsOf(this.meta)[action], this.store.doc, this.ready, () => {
      this.store.transition(action, {}, () => this.notifier.info({ title: `${DONE[action]} ${this.meta.noun}` }));
    });
  }

  private may(action: string): boolean {
    return this.session.can(`${this.meta.permission}:${action}`);
  }

  private closeForm(): void {
    if (this.editing()) {
      this.editing.set(false);
      this.store.endEdit();
    }
  }
}
