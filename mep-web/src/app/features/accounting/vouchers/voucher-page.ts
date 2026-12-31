import { ChangeDetectionStrategy, Component, computed, inject, viewChild } from '@angular/core';
import type { JournalVoucherView, JournalVoucherWriteRequest } from '@api/generated';
import { askReversal, DocumentDesk, DocumentPage } from '@core/approvals';
import { UnsavedChanges } from '@core/forms';
import { sum } from '@shared/decimal/decimal';
import { MepDate, MepDocumentFrame, MepDocumentLink, MepLedgerLines, MepLifecycleCan, MepMoney, MepRef } from '@ui';
import { VoucherForm } from './voucher-form';
import { VoucherStore } from './voucher.store';

/** Trang của một phiếu kế toán: xem, sửa bản nháp, duyệt, lập phiếu đảo. */
@Component({
  selector: 'mep-voucher-page',
  imports: [MepDate, MepDocumentFrame, MepDocumentLink, MepLedgerLines, MepMoney, MepRef, VoucherForm],
  providers: [VoucherStore, DocumentDesk, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-document-frame
      noun="Phiếu kế toán"
      listLink="/accounting/journal-vouchers"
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
      </ng-container>
      @if (store.doc(); as voucher) {
        @if (editing()) {
          <mep-voucher-form
            [voucher]="voucher"
            [busy]="store.saving()"
            [error]="store.error()"
            (submitted)="save($event)"
            (cancelled)="stopEditing()"
          />
        } @else {
          @if (voucher.status === 'DRAFT' && !balanced()) {
            <p class="mep-note" role="status">Nợ và Có chưa bằng nhau: sửa cho cân rồi mới gửi duyệt được.</p>
          }
          <dl class="mep-facts">
            <div>
              <dt>Tổng Nợ</dt>
              <dd data-testid="voucher-total"><mep-money [value]="voucher.totalDebit" /></dd>
            </div>
            <div>
              <dt>Ngày chứng từ</dt>
              <dd><mep-date [value]="voucher.docDate" /></dd>
            </div>
            <div>
              <dt>Đơn vị</dt>
              <dd><mep-ref kind="ORG_UNIT" [id]="voucher.orgUnitId" /></dd>
            </div>
            @if (voucher.reversalOfId !== null) {
              <div>
                <dt>Đảo của</dt>
                <dd><mep-document-link type="JOURNAL_VOUCHER" [id]="voucher.reversalOfId" /></dd>
              </div>
            }
            @if (voucher.reversedById !== null) {
              <div>
                <dt>Phiếu đảo</dt>
                <dd><mep-document-link type="JOURNAL_VOUCHER" [id]="voucher.reversedById" /></dd>
              </div>
            }
            <div>
              <dt>Diễn giải</dt>
              <dd>{{ voucher.description }}</dd>
            </div>
          </dl>
          <h2>Định khoản</h2>
          <mep-ledger-lines label="Định khoản" [lines]="voucher.lines" />
        }
      }
    </mep-document-frame>
  `,
})
export class VoucherPage extends DocumentPage<JournalVoucherView, JournalVoucherWriteRequest, 'reverse'> {
  protected readonly store = inject(VoucherStore);
  protected readonly form = viewChild(VoucherForm);

  protected readonly balanced = computed(() => {
    const voucher = this.store.doc();
    return voucher === null || sum(voucher.lines.map(({ credit }) => credit)) === voucher.totalDebit;
  });
  private readonly canWrite = computed(() => this.session.can('accounting.journal:create'));
  protected readonly can = computed<MepLifecycleCan>(() => ({
    ...this.approvalCan(),
    edit: this.canWrite() && this.store.doc()?.reversalOfId === null,
    submit: this.canWrite() && this.balanced(),
    delete: this.canWrite(),
  }));
  protected readonly canReverse = computed(() => {
    const voucher = this.store.doc();
    return (
      this.canWrite() && voucher?.status === 'POSTED' && voucher.reversalOfId === null && voucher.reversedById === null
    );
  });

  constructor() {
    super();
    this.openDesk({
      type: 'JOURNAL_VOUCHER',
      noun: 'phiếu kế toán',
      list: '/accounting/journal-vouchers',
      history: (id) => this.store.history(id),
      approveQuestion: () => ({ message: 'Duyệt xong thì ghi vào sổ cái ngay; muốn bỏ thì lập phiếu đảo.' }),
    });
  }

  protected reverse(): void {
    askReversal({
      notifier: this.notifier,
      router: this.router,
      store: this.store,
      ready: () => this.desk.ready(),
      noun: 'phiếu kế toán',
      path: '/accounting/journal-vouchers',
      effect: 'Phiếu đảo ghi ngược mọi dòng của phiếu này. Lý do thành diễn giải của phiếu đảo.',
    });
  }
}
