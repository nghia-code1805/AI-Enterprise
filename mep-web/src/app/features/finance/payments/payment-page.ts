import { ChangeDetectionStrategy, Component, computed, inject, viewChild } from '@angular/core';
import { ApiClient } from '@api/api-client';
import type { PaymentView, PaymentWriteRequest, SalaryPayable } from '@api/generated';
import { askReversal, DocumentDesk, DocumentPage } from '@core/approvals';
import { printout } from '@core/documents';
import { ErrorPresenter } from '@core/errors';
import { UnsavedChanges } from '@core/forms';
import { relatedData } from '@core/state';
import { compare } from '@shared/decimal/decimal';
import { MepDate, MepDocumentFrame, MepDocumentLink, MepDownloadButton, MepLifecycleCan, MepMoney, MepRef } from '@ui';
import { of } from 'rxjs';
import { BalanceNote } from '../common/balance-note';
import { CashAccounts } from '../common/cash-accounts';
import { kindText, PAYMENT_KIND, TAX_TYPE } from '../common/names';
import { SettledLines } from '../common/settled-lines';
import { PaymentEntry } from './payment-entry';
import { payableOf, PaymentStore } from './payment.store';

/** Trang của một phiếu chi: xem, sửa bản nháp, duyệt, in, lập phiếu đảo. */
@Component({
  selector: 'mep-payment-page',
  imports: [
    BalanceNote,
    MepDate,
    MepDocumentFrame,
    MepDocumentLink,
    MepDownloadButton,
    MepMoney,
    MepRef,
    PaymentEntry,
    SettledLines,
  ],
  providers: [PaymentStore, DocumentDesk, UnsavedChanges, CashAccounts],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-document-frame
      noun="Phiếu chi"
      listLink="/finance/payments"
      [store]="store"
      [desk]="desk"
      [can]="can()"
      [editing]="editing()"
      (edit)="startEditing()"
    >
      <ng-container actions>
        @if (canReverse()) {
          <button type="button" class="mep-button mep-button-secondary" [disabled]="!desk.ready()" (click)="reverse()">
            Lập phiếu đảo
          </button>
        }
        @if (account()?.kind === 'CASH') {
          <mep-download-button
            label="Tải bản in"
            fallbackName="phieu-chi.pdf"
            [load]="print"
            (failed)="presenter.present($event)"
          />
        }
      </ng-container>
      @if (store.doc(); as payment) {
        @if (editing()) {
          <mep-payment-entry
            [kind]="payment.kind"
            [payment]="payment"
            [busy]="store.saving()"
            [error]="store.error()"
            (submitted)="save($event)"
            (cancelled)="stopEditing()"
          />
        } @else {
          @if (payment.extraApprovalLevels > 0) {
            <p class="mep-note" data-testid="payment-extra-level">
              Tài khoản nhận vừa khai hoặc vừa đổi
              @if (payment.payeeChangedAt !== null) {
                (<mep-date [value]="payment.payeeChangedAt" mode="datetime" />)
              }
              nên phiếu có thêm một người duyệt. Gọi hỏi lại bên nhận trước khi duyệt.
            </p>
          }
          @for (warning of payment.warnings; track warning) {
            <p class="mep-note">{{ warning }}</p>
          }
          @if (waiting()) {
            <mep-balance-note [cashAccountId]="payment.cashAccountId" [amount]="payment.amount" />
          }
          @if (payment.status === 'APPROVED') {
            <p class="mep-form-hint" role="status">Đã duyệt, đang chờ ghi sổ. Ghi sổ xong mới lập được phiếu đảo.</p>
          }
          <dl class="mep-facts">
            <div>
              <dt>Số tiền</dt>
              <dd data-testid="payment-amount"><mep-money [value]="payment.amount" /></dd>
            </div>
            <div>
              <dt>Loại</dt>
              <dd>{{ kindLabel() }}</dd>
            </div>
            @if (payment.supplierId !== null) {
              <div>
                <dt>Nhà cung cấp</dt>
                <dd><mep-ref kind="SUPPLIER" [id]="payment.supplierId" /></dd>
              </div>
            }
            @if (payment.customerId !== null) {
              <div>
                <dt>Khách hàng</dt>
                <dd><mep-ref kind="CUSTOMER" [id]="payment.customerId" /></dd>
              </div>
            }
            <div>
              <dt>Người nhận tiền</dt>
              <dd>{{ payment.payeeName }}</dd>
            </div>
            @if (payment.payeeAccountNoMasked !== null) {
              <div>
                <dt>Tài khoản nhận</dt>
                <dd>
                  {{ payment.payeeBankName }}, {{ payment.payeeAccountNoMasked }}, {{ payment.payeeAccountHolder }}
                </dd>
              </div>
            }
            <div>
              <dt>Quỹ</dt>
              <dd>{{ accounts.nameOf(payment.cashAccountId) }}</dd>
            </div>
            <div>
              <dt>Ngày chứng từ</dt>
              <dd><mep-date [value]="payment.docDate" /></dd>
            </div>
            <div>
              <dt>Đơn vị</dt>
              <dd><mep-ref kind="ORG_UNIT" [id]="payment.orgUnitId" /></dd>
            </div>
            @if (payable.data(); as found) {
              <div>
                <dt>{{ payment.kind === 'SALARY' ? 'Đợt chi lương' : 'Tạm ứng lương' }}</dt>
                <dd>{{ found.reference }}, {{ found.headcount }} người</dd>
              </div>
            }
            @if (payment.lateReason !== null) {
              <div>
                <dt>Lý do chi muộn</dt>
                <dd>{{ payment.lateReason }}</dd>
              </div>
            }
            @if (payment.reversalOfId !== null) {
              <div>
                <dt>Đảo của</dt>
                <dd><mep-document-link type="PAYMENT" [id]="payment.reversalOfId" /></dd>
              </div>
            }
            @if (payment.reversedById !== null) {
              <div>
                <dt>Phiếu đảo</dt>
                <dd><mep-document-link type="PAYMENT" [id]="payment.reversedById" /></dd>
              </div>
            }
            <div>
              <dt>Diễn giải</dt>
              <dd>{{ payment.description }}</dd>
            </div>
          </dl>
          @if (payable.failed()) {
            <p class="mep-note" role="alert">
              Chưa tải được đợt chi của phiếu này.
              <button type="button" class="mep-link-button" (click)="payable.reload()">Thử lại</button>
            </p>
          }
          @if (waiting() && (payable.data()?.changedAccounts ?? 0) > 0) {
            <p class="mep-note" data-testid="payable-changed">
              {{ payable.data()?.changedAccounts }} người có tài khoản nhận lương đã đổi sau khi lập đợt. Nhân sự kiểm
              lại trước khi chi.
            </p>
          }
          @if (payment.lines.length > 0) {
            <h2>{{ payment.kind === 'SUPPLIER' ? 'Khoản nợ được trả' : 'Khoản nợ khách hàng được trả' }}</h2>
            <mep-settled-lines label="Khoản nợ được trả" [lines]="payment.lines" />
          }
          @if (prepaid()) {
            <p class="mep-note" data-testid="payment-prepaid">
              <mep-money [value]="payment.unallocatedAmount" /> đồng là tiền trả trước cho nhà cung cấp.
            </p>
          }
          @if (parts(); as found) {
            <h2>{{ found.title }}</h2>
            <dl class="mep-facts">
              @for (part of found.rows; track part.label) {
                <div>
                  <dt>{{ part.label }}</dt>
                  <dd><mep-money [value]="part.amount" /></dd>
                </div>
              }
            </dl>
          }
        }
      }
    </mep-document-frame>
  `,
})
export class PaymentPage extends DocumentPage<PaymentView, PaymentWriteRequest, 'reverse'> {
  protected readonly store = inject(PaymentStore);
  protected readonly accounts = inject(CashAccounts);
  protected readonly presenter = inject(ErrorPresenter);
  private readonly client = inject(ApiClient);
  protected readonly form = viewChild(PaymentEntry);
  protected readonly print = () => printout(this.client, 'payment', this.id());

  protected readonly account = computed(() => this.accounts.find(this.store.doc()?.cashAccountId));
  protected readonly kindLabel = computed(() => {
    const payment = this.store.doc();
    return payment === null ? '' : kindText(PAYMENT_KIND[payment.kind], payment.reversalOfId);
  });
  /** Tiền chưa ra khỏi quỹ: số dư và tài khoản nhận còn đáng xem. */
  protected readonly waiting = computed(() => {
    const payment = this.store.doc();
    return (
      payment !== null &&
      payment.reversalOfId === null &&
      (payment.status === 'DRAFT' || payment.status === 'PENDING_APPROVAL')
    );
  });
  protected readonly prepaid = computed(() => {
    const payment = this.store.doc();
    return payment?.kind === 'SUPPLIER' && compare(payment.unallocatedAmount, '0') > 0;
  });
  /** Các phần của phiếu nộp bảo hiểm, thuế. */
  protected readonly parts = computed(() => {
    const payment = this.store.doc();
    if (payment === null) {
      return null;
    }
    if (payment.contribution !== null) {
      const { month, amounts } = payment.contribution;
      const rows = [
        { label: 'Bảo hiểm xã hội', amount: amounts.socialInsurance },
        { label: 'Bảo hiểm y tế', amount: amounts.healthInsurance },
        { label: 'Bảo hiểm thất nghiệp', amount: amounts.unemploymentInsurance },
        { label: 'Kinh phí công đoàn', amount: amounts.unionFee },
        { label: 'Thuế thu nhập cá nhân', amount: amounts.incomeTax },
      ];
      return {
        title: `Nộp cho tháng lương ${month.slice(5, 7)}/${month.slice(0, 4)}`,
        rows: rows.filter(({ amount }) => compare(amount, '0') !== 0),
      };
    }
    return payment.taxLines.length === 0
      ? null
      : {
          title: 'Các khoản thuế',
          rows: payment.taxLines.map(({ taxType, period, accountCode, amount }) => ({
            label: `${TAX_TYPE[taxType].label}, kỳ ${period}, tài khoản ${accountCode}`,
            amount,
          })),
        };
  });
  protected readonly payable = relatedData<PaymentView, SalaryPayable | null>(this.store.doc, [], null, (payment) =>
    payment.payableId === null ? of(null) : payableOf(this.client, payment.id),
  );

  private readonly canWrite = computed(() => this.session.can('finance.payment:create'));
  protected readonly can = computed<MepLifecycleCan>(() => ({
    ...this.approvalCan(),
    edit: this.canWrite() && this.store.doc()?.reversalOfId === null,
    submit: this.canWrite(),
    delete: this.canWrite(),
  }));
  protected readonly canReverse = computed(() => {
    const payment = this.store.doc();
    return (
      this.canWrite() && payment?.status === 'POSTED' && payment.reversalOfId === null && payment.reversedById === null
    );
  });

  constructor() {
    super();
    this.openDesk({
      type: 'PAYMENT',
      noun: 'phiếu chi',
      list: '/finance/payments',
      history: (id) => this.store.history(id),
      approveQuestion: () => ({ message: this.effectText() }),
    });
  }

  protected reverse(): void {
    askReversal({
      notifier: this.notifier,
      router: this.router,
      store: this.store,
      ready: () => this.desk.ready(),
      noun: 'phiếu chi',
      path: '/finance/payments',
      effect: 'Phiếu đảo trả số tiền về quỹ và mở lại các khoản mà phiếu này đã trả.',
    });
  }

  private effectText(): string {
    return this.store.doc()?.reversalOfId != null
      ? 'Duyệt xong thì số tiền trở lại quỹ và các khoản của phiếu gốc mở lại.'
      : 'Duyệt xong thì số tiền được ghi giảm khỏi quỹ. Đối chiếu người nhận và số tiền trước khi duyệt.';
  }
}
