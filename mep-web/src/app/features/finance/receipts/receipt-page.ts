import { ChangeDetectionStrategy, Component, computed, inject, viewChild } from '@angular/core';
import { ApiClient } from '@api/api-client';
import type { ReceiptView, ReceiptWriteRequest } from '@api/generated';
import { askReversal, DocumentDesk, DocumentPage } from '@core/approvals';
import { printout } from '@core/documents';
import { ErrorPresenter } from '@core/errors';
import { UnsavedChanges } from '@core/forms';
import { compare } from '@shared/decimal/decimal';
import { MepDate, MepDocumentFrame, MepDocumentLink, MepDownloadButton, MepLifecycleCan, MepMoney, MepRef } from '@ui';
import { CashAccounts } from '../common/cash-accounts';
import { kindText, RECEIPT_KIND } from '../common/names';
import { SettledLines } from '../common/settled-lines';
import { ReceiptForm } from './receipt-form';
import { ReceiptStore } from './receipt.store';
import { SalaryReturnForm } from './salary-return-form';

/** Trang của một phiếu thu: xem, sửa bản nháp, duyệt, in, lập phiếu đảo. */
@Component({
  selector: 'mep-receipt-page',
  imports: [
    MepDate,
    MepDocumentFrame,
    MepDocumentLink,
    MepDownloadButton,
    MepMoney,
    MepRef,
    ReceiptForm,
    SalaryReturnForm,
    SettledLines,
  ],
  providers: [ReceiptStore, DocumentDesk, UnsavedChanges, CashAccounts],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-document-frame
      noun="Phiếu thu"
      listLink="/finance/receipts"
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
            fallbackName="phieu-thu.pdf"
            [load]="print"
            (failed)="presenter.present($event)"
          />
        }
      </ng-container>
      @if (store.doc(); as receipt) {
        @if (editing()) {
          @if (partnerKind(); as kind) {
            <mep-receipt-form
              [kind]="kind"
              [receipt]="receipt"
              [busy]="store.saving()"
              [error]="store.error()"
              (submitted)="save($event)"
              (cancelled)="stopEditing()"
            />
          } @else {
            <mep-salary-return-form
              [receipt]="receipt"
              [busy]="store.saving()"
              [error]="store.error()"
              (submitted)="save($event)"
              (cancelled)="stopEditing()"
            />
          }
        } @else {
          @for (warning of receipt.warnings; track warning) {
            <p class="mep-note">{{ warning }}</p>
          }
          @if (receipt.status === 'APPROVED') {
            <p class="mep-form-hint" role="status">Đã duyệt, đang chờ ghi sổ. Ghi sổ xong mới lập được phiếu đảo.</p>
          }
          <dl class="mep-facts">
            <div>
              <dt>Số tiền</dt>
              <dd data-testid="receipt-amount"><mep-money [value]="receipt.amount" /></dd>
            </div>
            <div>
              <dt>Loại</dt>
              <dd>{{ kindLabel() }}</dd>
            </div>
            @if (receipt.customerId !== null) {
              <div>
                <dt>Khách hàng</dt>
                <dd><mep-ref kind="CUSTOMER" [id]="receipt.customerId" /></dd>
              </div>
            }
            @if (receipt.supplierId !== null) {
              <div>
                <dt>Nhà cung cấp</dt>
                <dd><mep-ref kind="SUPPLIER" [id]="receipt.supplierId" /></dd>
              </div>
            }
            <div>
              <dt>Người nộp tiền</dt>
              <dd>{{ receipt.payerName }}</dd>
            </div>
            <div>
              <dt>Quỹ</dt>
              <dd>{{ accounts.nameOf(receipt.cashAccountId) }}</dd>
            </div>
            <div>
              <dt>Ngày chứng từ</dt>
              <dd><mep-date [value]="receipt.docDate" /></dd>
            </div>
            <div>
              <dt>Đơn vị</dt>
              <dd><mep-ref kind="ORG_UNIT" [id]="receipt.orgUnitId" /></dd>
            </div>
            @if (receipt.bankRef !== null) {
              <div>
                <dt>Số tham chiếu của ngân hàng</dt>
                <dd>{{ receipt.bankRef }}</dd>
              </div>
            }
            @if (receipt.reversalOfId !== null) {
              <div>
                <dt>Đảo của</dt>
                <dd><mep-document-link type="RECEIPT" [id]="receipt.reversalOfId" /></dd>
              </div>
            }
            @if (receipt.reversedById !== null) {
              <div>
                <dt>Phiếu đảo</dt>
                <dd><mep-document-link type="RECEIPT" [id]="receipt.reversedById" /></dd>
              </div>
            }
            <div>
              <dt>Diễn giải</dt>
              <dd>{{ receipt.description }}</dd>
            </div>
          </dl>
          @if (receipt.lines.length > 0) {
            <h2>Khoản nợ được đóng</h2>
            <mep-settled-lines label="Khoản nợ được đóng" [lines]="receipt.lines" />
          }
          @if (prepaid()) {
            <p class="mep-note" data-testid="receipt-prepaid">
              <mep-money [value]="receipt.unallocatedAmount" /> đồng
              {{ receipt.kind === 'CUSTOMER' ? 'là tiền khách trả trước' : 'chưa gắn với khoản nào' }}.
            </p>
          }
          @if (receipt.salaryLines.length > 0) {
            <h2>Khoản lương bị trả lại</h2>
            <ul class="mep-row-list">
              @for (line of receipt.salaryLines; track line.payoutLineId) {
                <li>
                  Bảng lương {{ line.payrollNo }}, tài khoản
                  {{ line.accountSuffix === null ? '—' : '••••' + line.accountSuffix }}:
                  <mep-money [value]="line.amount" />
                </li>
              }
            </ul>
          }
        }
      }
    </mep-document-frame>
  `,
})
export class ReceiptPage extends DocumentPage<ReceiptView, ReceiptWriteRequest, 'reverse'> {
  protected readonly store = inject(ReceiptStore);
  protected readonly accounts = inject(CashAccounts);
  protected readonly presenter = inject(ErrorPresenter);
  private readonly client = inject(ApiClient);
  private readonly partnerForm = viewChild(ReceiptForm);
  private readonly salaryForm = viewChild(SalaryReturnForm);
  protected readonly form = computed(() => this.partnerForm() ?? this.salaryForm());
  protected readonly print = () => printout(this.client, 'receipt', this.id());

  protected readonly account = computed(() => this.accounts.find(this.store.doc()?.cashAccountId));
  protected readonly partnerKind = computed(() => {
    const kind = this.store.doc()?.kind;
    return kind === undefined || kind === 'SALARY_RETURN' ? null : kind;
  });
  protected readonly kindLabel = computed(() => {
    const receipt = this.store.doc();
    return receipt === null ? '' : kindText(RECEIPT_KIND[receipt.kind], receipt.reversalOfId);
  });
  protected readonly prepaid = computed(() => {
    const receipt = this.store.doc();
    return receipt !== null && receipt.kind !== 'SALARY_RETURN' && compare(receipt.unallocatedAmount, '0') > 0;
  });
  /** Quyền thu ngân hàng chỉ dùng được với phiếu của tài khoản ngân hàng (TK-285). */
  private readonly canWrite = computed(
    () =>
      this.session.can('finance.receipt:create') ||
      (this.session.can('finance.bank-receipt:create') && this.account()?.kind === 'BANK'),
  );
  protected readonly can = computed<MepLifecycleCan>(() => ({
    ...this.approvalCan(),
    edit: this.canWrite() && this.store.doc()?.reversalOfId === null,
    submit: this.canWrite(),
    delete: this.canWrite(),
  }));
  protected readonly canReverse = computed(() => {
    const receipt = this.store.doc();
    return (
      this.canWrite() && receipt?.status === 'POSTED' && receipt.reversalOfId === null && receipt.reversedById === null
    );
  });

  constructor() {
    super();
    this.openDesk({
      type: 'RECEIPT',
      noun: 'phiếu thu',
      list: '/finance/receipts',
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
      noun: 'phiếu thu',
      path: '/finance/receipts',
      effect: 'Phiếu đảo rút số tiền khỏi quỹ và mở lại các khoản nợ mà phiếu này đã đóng.',
    });
  }

  private effectText(): string {
    const receipt = this.store.doc();
    if (receipt?.reversalOfId != null) {
      return 'Duyệt xong thì số tiền bị rút khỏi quỹ và các khoản nợ của phiếu gốc mở lại.';
    }
    return receipt?.kind === 'SALARY_RETURN'
      ? 'Duyệt xong thì ghi tăng tiền gửi, và nhân sự lập được đợt chi lương khác cho các khoản này.'
      : 'Duyệt xong thì ghi tăng quỹ và giảm công nợ của các khoản đã chọn.';
  }
}
