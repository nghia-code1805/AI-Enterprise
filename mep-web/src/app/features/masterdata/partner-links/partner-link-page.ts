import { ChangeDetectionStrategy, Component, computed, effect, inject, input, untracked } from '@angular/core';
import { SessionStore } from '@core/session';
import { Notifier, Question } from '@shared/notify/notifier';
import { MepDate, MepPageHeader, MepRef, MepTag, MepProblemNote } from '@ui';
import { askThen } from '@shared/notify/ask-then';
import { LINK_STATUS, LinkAction, PartnerLinkStore } from './partner-link.store';

const QUESTIONS: Readonly<Record<LinkAction, Question>> = {
  approve: {
    title: 'Duyệt liên kết?',
    message: 'Duyệt xong thì kế toán bù trừ được khoản phải thu với khoản phải trả của hai bên này.',
    acceptLabel: 'Duyệt',
  },
  cancel: { title: 'Hủy đề nghị liên kết?', acceptLabel: 'Hủy đề nghị', danger: true },
  deactivate: {
    title: 'Ngừng liên kết?',
    message: 'Không lập được chứng từ bù trừ mới cho cặp này. Muốn nối lại thì phải lập đề nghị mới.',
    acceptLabel: 'Ngừng liên kết',
    danger: true,
  },
};

const DONE: Readonly<Record<LinkAction, string>> = {
  approve: 'Đã duyệt liên kết',
  cancel: 'Đã hủy đề nghị',
  deactivate: 'Đã ngừng liên kết',
};

/** Một liên kết bù trừ: xem, duyệt, hủy đề nghị, ngừng. Hàng chờ duyệt mở thẳng tới đây. */
@Component({
  selector: 'mep-partner-link-page',
  imports: [MepDate, MepPageHeader, MepRef, MepTag, MepProblemNote],
  providers: [PartnerLinkStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Liên kết bù trừ" backLink="/masterdata/partner-links" backLabel="Các liên kết">
      @if (store.doc(); as link) {
        <mep-tag status [label]="statuses[link.status].label" [tone]="statuses[link.status].tone" />
      }
      <ng-container actions>
        @if (can().approve) {
          <button type="button" class="mep-button" [disabled]="!store.idle()" (click)="act('approve')">Duyệt</button>
        }
        @if (can().cancel) {
          <button type="button" class="mep-button mep-button-danger" [disabled]="!store.idle()" (click)="act('cancel')">
            Hủy đề nghị
          </button>
        }
        @if (can().deactivate) {
          <button
            type="button"
            class="mep-button mep-button-secondary"
            [disabled]="!store.idle()"
            (click)="act('deactivate')"
          >
            Ngừng liên kết
          </button>
        }
      </ng-container>
      @if (own()) {
        <p class="mep-note">Bạn đã lập đề nghị này nên cần một người khác duyệt.</p>
      }
      <mep-problem-note [error]="store.error()" />
    </mep-page-header>
    @if (store.doc(); as link) {
      <dl class="mep-facts">
        <div>
          <dt>Khách hàng</dt>
          <dd><mep-ref kind="CUSTOMER" [id]="link.customerId" /></dd>
        </div>
        <div>
          <dt>Nhà cung cấp</dt>
          <dd><mep-ref kind="SUPPLIER" [id]="link.supplierId" /></dd>
        </div>
        <div>
          <dt>Mã số thuế chung</dt>
          <dd>{{ link.taxCode }}</dd>
        </div>
        <div>
          <dt>Bù trừ được từ ngày</dt>
          <dd><mep-date [value]="link.effectiveFrom" /></dd>
        </div>
        <div>
          <dt>Ghi chú</dt>
          <dd>{{ link.note ?? '—' }}</dd>
        </div>
        <div>
          <dt>Người đề nghị</dt>
          <dd><mep-ref kind="USER" [id]="link.createdBy" /></dd>
        </div>
        @if (link.approvedAt !== null) {
          <div>
            <dt>Người duyệt</dt>
            <dd>
              <mep-ref kind="USER" [id]="link.approvedBy" />, <mep-date [value]="link.approvedAt" mode="datetime" />
            </dd>
          </div>
        }
      </dl>
    } @else if (store.error() !== null) {
      <p>
        Không mở được liên kết này.
        <button type="button" class="mep-link-button" (click)="store.reload()">Thử lại</button>
      </p>
    } @else {
      <p role="status">Đang tải…</p>
    }
  `,
})
export class PartnerLinkPage {
  /** Từ đường dẫn `:id`. */
  readonly id = input.required<string>();

  protected readonly store = inject(PartnerLinkStore);
  private readonly session = inject(SessionStore);
  private readonly notifier = inject(Notifier);

  protected readonly statuses = LINK_STATUS;
  /** Có quyền duyệt nhưng chính mình đề nghị. */
  protected readonly own = computed(() => {
    const link = this.store.doc();
    const me = this.session.me()?.userId ?? null;
    return link?.status === 'PENDING' && me !== null && link.createdBy === me && this.may('approve');
  });
  protected readonly can = computed(() => {
    const status = this.store.doc()?.status;
    return {
      approve: status === 'PENDING' && this.may('approve') && !this.own(),
      cancel: status === 'PENDING' && this.may('cancel'),
      deactivate: status === 'ACTIVE' && this.may('update'),
    };
  });

  constructor() {
    effect(() => {
      const id = this.id();
      untracked(() => {
        this.store.load(id);
      });
    });
  }

  protected act(action: LinkAction): void {
    askThen(this.notifier, QUESTIONS[action], this.store.doc, this.store.idle, () => {
      this.store.transition(action, {}, () => {
        this.notifier.info({ title: DONE[action] });
      });
    });
  }

  private may(action: string): boolean {
    return this.session.can(`masterdata.customer-supplier-link:${action}`);
  }
}
