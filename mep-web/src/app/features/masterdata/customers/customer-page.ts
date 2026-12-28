import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  input,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { Router } from '@angular/router';
import type { CustomerView } from '@api/generated';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { SessionStore } from '@core/session';
import { Notifier, Question } from '@shared/notify/notifier';
import { MepPageHeader, MepRef, MepTab, MepTabs, MepTag } from '@ui';
import { CustomerBankTab } from './customer-bank-tab';
import { CustomerCreditTab } from './customer-credit-tab';
import { CustomerForm, CustomerFormValue } from './customer-form';
import { CustomerIdentityTab } from './customer-identity-tab';
import { CUSTOMER_STATUS } from './customer-status';
import { CustomerAction, CustomerStore } from './customer.store';

const QUESTIONS: Readonly<Record<CustomerAction, Question>> = {
  approve: {
    title: 'Duyệt khách hàng?',
    message:
      'Duyệt xong thì lập được báo giá, đơn bán cho khách hàng này, và tên, mã số thuế không sửa thẳng được nữa.',
    acceptLabel: 'Duyệt',
  },
  cancel: {
    title: 'Hủy khách hàng chờ duyệt?',
    message: 'Mã và mã số thuế được dùng lại cho khách hàng khác. Việc này không lấy lại được.',
    acceptLabel: 'Hủy khách hàng',
    danger: true,
  },
  deactivate: {
    title: 'Ngừng dùng khách hàng?',
    message: 'Khách hàng không còn chọn được ở chứng từ mới. Chứng từ đã có giữ nguyên.',
    acceptLabel: 'Ngừng dùng',
  },
  reactivate: { title: 'Dùng lại khách hàng?', acceptLabel: 'Dùng lại' },
};

const DONE: Readonly<Record<CustomerAction, string>> = {
  approve: 'Đã duyệt khách hàng',
  cancel: 'Đã hủy khách hàng',
  deactivate: 'Đã ngừng dùng khách hàng',
  reactivate: 'Khách hàng đã dùng lại được',
};

/** Trang chi tiết khách hàng. Thẻ đang mở nằm ở `?tab=` nên gửi liên kết tới đúng thẻ được. */
@Component({
  selector: 'mep-customer-page',
  imports: [
    CustomerBankTab,
    CustomerCreditTab,
    CustomerForm,
    CustomerIdentityTab,
    MepPageHeader,
    MepRef,
    MepTabs,
    MepTag,
  ],
  providers: [CustomerStore, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (store.doc(); as customer) {
      <mep-page-header
        backLink="/masterdata/customers"
        backLabel="Khách hàng"
        [title]="customer.code + ' · ' + customer.name"
      >
        <mep-tag status [label]="statuses[customer.status].label" [tone]="statuses[customer.status].tone" />
        <ng-container actions>
          @if (can().approve) {
            <button type="button" class="mep-button" [disabled]="!ready()" (click)="act('approve')">Duyệt</button>
          }
          @if (can().cancel) {
            <button type="button" class="mep-button mep-button-danger" [disabled]="!ready()" (click)="act('cancel')">
              Hủy khách hàng
            </button>
          }
          @if (can().deactivate) {
            <button
              type="button"
              class="mep-button mep-button-secondary"
              [disabled]="!ready()"
              (click)="act('deactivate')"
            >
              Ngừng dùng
            </button>
          }
          @if (can().reactivate) {
            <button
              type="button"
              class="mep-button mep-button-secondary"
              [disabled]="!ready()"
              (click)="act('reactivate')"
            >
              Dùng lại
            </button>
          }
        </ng-container>
        @if (blockedReason(); as reason) {
          <p class="mep-note" data-testid="approve-blocked">{{ reason }}</p>
        }
      </mep-page-header>
      <mep-tabs label="Thông tin khách hàng" [tabs]="tabs()" [active]="active()" (activeChange)="open($event)" />
      <section role="tabpanel" [id]="'panel-' + active()" [attr.aria-labelledby]="'tab-' + active()">
        @switch (active()) {
          @case ('credit') {
            <mep-customer-credit-tab [customer]="customer" />
          }
          @case ('identity') {
            <mep-customer-identity-tab [customer]="customer" />
          }
          @case ('bank') {
            <mep-customer-bank-tab [customer]="customer" />
          }
          @default {
            @if (editing()) {
              <mep-customer-form
                [customer]="customer"
                [busy]="store.saving()"
                [error]="store.error()"
                (submitted)="save($event)"
                (cancelled)="stopEditing()"
              />
            } @else {
              <dl class="mep-facts">
                <div>
                  <dt>Mã số thuế</dt>
                  <dd>{{ customer.taxCode ?? '—' }}</dd>
                </div>
                <div>
                  <dt>Địa chỉ</dt>
                  <dd>{{ customer.address ?? '—' }}</dd>
                </div>
                <div>
                  <dt>Số ngày được nợ</dt>
                  <dd>{{ customer.paymentTermDays }}</dd>
                </div>
                <div>
                  <dt>Người tạo</dt>
                  <dd><mep-ref kind="USER" [id]="customer.createdBy" /></dd>
                </div>
                <div>
                  <dt>Người duyệt</dt>
                  <dd><mep-ref kind="USER" [id]="customer.approvedBy" /></dd>
                </div>
              </dl>
              @if (can().edit) {
                <div class="mep-form-actions">
                  <button type="button" class="mep-button" [disabled]="!store.idle()" (click)="startEditing()">
                    Sửa
                  </button>
                </div>
              }
            }
          }
        }
      </section>
    } @else if (store.error(); as error) {
      <mep-page-header title="Khách hàng" backLink="/masterdata/customers" backLabel="Khách hàng" />
      <p role="alert">
        Không mở được khách hàng. {{ error.detail }}
        <button type="button" class="mep-link-button" (click)="store.reload()">Thử lại</button>
      </p>
    } @else {
      <p role="status">Đang tải…</p>
    }
  `,
})
export class CustomerPage implements TracksUnsavedChanges {
  /** Từ đường dẫn `:id`. */
  readonly id = input.required<string>();
  /** Từ `?tab=`. */
  readonly tab = input<string>();

  readonly unsaved = inject(UnsavedChanges);
  protected readonly store = inject(CustomerStore);
  private readonly session = inject(SessionStore);
  private readonly notifier = inject(Notifier);
  private readonly router = inject(Router);
  private readonly form = viewChild(CustomerForm);

  protected readonly statuses = CUSTOMER_STATUS;
  protected readonly editing = signal(false);
  /** Đang sửa thì các nút ở đầu trang tắt: duyệt lúc này là duyệt bản chưa có những gì vừa gõ. */
  protected readonly ready = computed(() => this.store.idle() && !this.editing());

  /** Lõi không cho người tạo hay người đã sửa bản nháp duyệt (ADR 0028); ở đây biết được người tạo và người sửa cuối. */
  protected readonly blockedReason = computed(() => {
    const customer = this.store.doc();
    if (customer?.status !== 'DRAFT' || !this.session.can('masterdata.customer:approve')) {
      return null;
    }
    const me = this.session.me()?.userId ?? null;
    return me !== null && (customer.createdBy === me || customer.updatedBy === me)
      ? 'Bạn đã tạo hoặc sửa khách hàng này nên cần một người khác duyệt.'
      : null;
  });

  protected readonly can = computed(() => {
    const status = this.store.doc()?.status;
    const update = this.session.can('masterdata.customer:update');
    return {
      edit: update && status !== 'CANCELLED',
      approve: status === 'DRAFT' && this.session.can('masterdata.customer:approve') && this.blockedReason() === null,
      cancel: status === 'DRAFT' && this.session.can('masterdata.customer:cancel'),
      deactivate: update && status === 'ACTIVE',
      reactivate: update && status === 'INACTIVE',
    };
  });

  protected readonly tabs = computed<MepTab[]>(() => {
    const status = this.store.doc()?.status;
    const any = (...codes: string[]): boolean => codes.some((code) => this.session.can(code));
    return [
      { key: 'info', label: 'Thông tin chung' },
      ...(any('masterdata.customer-credit-limit:update', 'masterdata.customer-credit-limit:approve')
        ? [{ key: 'credit', label: 'Hạn mức công nợ' }]
        : []),
      ...((status === 'ACTIVE' || status === 'INACTIVE') &&
      any('masterdata.customer:update', 'masterdata.customer:approve')
        ? [{ key: 'identity', label: 'Đổi tên, mã số thuế' }]
        : []),
      ...(any('masterdata.customer-bank-account:read') ? [{ key: 'bank', label: 'Tài khoản ngân hàng' }] : []),
    ];
  });
  /** Thẻ trên địa chỉ trang mà người dùng không mở được thì về thẻ đầu. */
  protected readonly active = computed(() => {
    const wanted = this.tab();
    return this.tabs().find((tab) => tab.key === wanted)?.key ?? 'info';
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

  protected async open(key: string): Promise<void> {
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

  protected startEditing(): void {
    this.store.beginEdit();
    this.editing.set(true);
  }

  protected async stopEditing(): Promise<void> {
    if (await this.unsaved.confirmDiscard()) {
      this.closeForm();
    }
  }

  protected save(value: CustomerFormValue): void {
    const { name, taxCode, address, paymentTermDays } = value;
    this.store.save({ kind: 'details', body: { name, taxCode, address, paymentTermDays } }, () => {
      this.form()?.markSaved();
      this.closeForm();
      this.notifier.info({ title: 'Đã lưu' });
    });
  }

  protected act(action: CustomerAction): void {
    // Nội dung người dùng vừa đọc là nội dung được duyệt: `ETag` chốt trước khi hỏi, không phải lúc bấm đồng ý.
    const seen: CustomerView | null = this.store.doc();
    this.notifier.ask(QUESTIONS[action]).subscribe((answer) => {
      if (answer === null || !this.ready()) {
        return;
      }
      if (this.store.doc() !== seen) {
        this.notifier.info({
          title: 'Khách hàng vừa được cập nhật',
          detail: 'Hãy xem lại thông tin mới trên trang rồi bấm lại.',
        });
        return;
      }
      this.store.transition(action, {}, () => this.notifier.info({ title: DONE[action] }));
    });
  }

  private closeForm(): void {
    if (this.editing()) {
      this.editing.set(false);
      this.store.endEdit();
    }
  }
}
