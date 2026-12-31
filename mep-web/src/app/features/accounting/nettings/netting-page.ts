import { ChangeDetectionStrategy, Component, computed, inject, viewChild } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { NettingVoucherView, NettingVoucherWriteRequest, PartnerType } from '@api/generated';
import { askReversal, DocumentDesk, DocumentPage } from '@core/approvals';
import { UnsavedChanges } from '@core/forms';
import { MepDate, MepDocumentFrame, MepDocumentLink, MepLifecycleCan, MepMoney, MepRef } from '@ui';
import { openItemName } from '../common/open-item-choice';
import { NettingForm } from './netting-form';
import { NettingStore } from './netting.store';

/** Trang của một chứng từ bù trừ công nợ. */
@Component({
  selector: 'mep-netting-page',
  imports: [MepDate, MepDocumentFrame, MepDocumentLink, MepMoney, MepRef, NettingForm, RouterLink],
  providers: [NettingStore, DocumentDesk, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-document-frame
      noun="Chứng từ bù trừ"
      listLink="/accounting/nettings"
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
          <mep-netting-form
            [voucher]="voucher"
            [busy]="store.saving()"
            [error]="store.error()"
            (submitted)="save($event)"
            (cancelled)="stopEditing()"
          />
        } @else {
          <dl class="mep-facts">
            <div>
              <dt>Số bù trừ</dt>
              <dd data-testid="netting-amount"><mep-money [value]="voucher.amount" /></dd>
            </div>
            <div>
              <dt>Khách hàng</dt>
              <dd><mep-ref kind="CUSTOMER" [id]="voucher.customerId" /></dd>
            </div>
            <div>
              <dt>Nhà cung cấp</dt>
              <dd><mep-ref kind="SUPPLIER" [id]="voucher.supplierId" /></dd>
            </div>
            <div>
              <dt>Ngày chứng từ</dt>
              <dd><mep-date [value]="voucher.docDate" /></dd>
            </div>
            <div>
              <dt>Biên bản bù trừ</dt>
              <dd>{{ voucher.minutesNo }}, ngày <mep-date [value]="voucher.minutesDate" /></dd>
            </div>
            <div>
              <dt>Đơn vị</dt>
              <dd><mep-ref kind="ORG_UNIT" [id]="voucher.orgUnitId" /></dd>
            </div>
            @if (voucher.reversalOfId !== null) {
              <div>
                <dt>Đảo của</dt>
                <dd><mep-document-link type="NETTING_VOUCHER" [id]="voucher.reversalOfId" /></dd>
              </div>
            }
            @if (voucher.reversedById !== null) {
              <div>
                <dt>Phiếu đảo</dt>
                <dd><mep-document-link type="NETTING_VOUCHER" [id]="voucher.reversedById" /></dd>
              </div>
            }
            <div>
              <dt>Diễn giải</dt>
              <dd>{{ voucher.description }}</dd>
            </div>
          </dl>
          @for (side of sides(); track side.heading) {
            <h2>{{ side.heading }}</h2>
            <ul class="mep-row-list" [attr.aria-label]="side.heading">
              @for (line of side.lines; track line.lineNo) {
                <li>
                  @if (seesItems()) {
                    <a [routerLink]="'/accounting/open-items/' + line.openItemId">{{
                      name(line.openItem, line.openItem.docNo)
                    }}</a>
                  } @else {
                    <span>{{ name(line.openItem, line.openItem.docNo) }}</span>
                  }
                  <span class="mep-form-hint">ngày <mep-date [value]="line.openItem.docDate" /></span>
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
export class NettingPage extends DocumentPage<NettingVoucherView, NettingVoucherWriteRequest, 'reverse'> {
  protected readonly store = inject(NettingStore);
  protected readonly form = viewChild(NettingForm);

  protected readonly name = openItemName;
  protected readonly sides = computed(() => {
    const of = (type: PartnerType) => (this.store.doc()?.lines ?? []).filter(({ partnerType }) => partnerType === type);
    return [
      { heading: 'Khoản phải thu khách hàng', lines: of('CUSTOMER') },
      { heading: 'Khoản phải trả nhà cung cấp', lines: of('SUPPLIER') },
    ];
  });
  protected readonly seesItems = computed(() => this.session.can('accounting.open-item:read'));
  private readonly canWrite = computed(() => this.session.can('accounting.netting:create'));
  protected readonly can = computed<MepLifecycleCan>(() => ({
    ...this.approvalCan(),
    edit: this.canWrite() && this.store.doc()?.reversalOfId === null,
    submit: this.canWrite(),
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
      type: 'NETTING_VOUCHER',
      noun: 'chứng từ bù trừ',
      list: '/accounting/nettings',
      history: (id) => this.store.history(id),
      approveQuestion: () => ({
        message: 'Duyệt xong thì ghi sổ và khớp các khoản hai bên ngay; muốn bỏ thì lập phiếu đảo.',
      }),
    });
  }

  protected reverse(): void {
    askReversal({
      notifier: this.notifier,
      router: this.router,
      store: this.store,
      ready: () => this.desk.ready(),
      noun: 'chứng từ bù trừ',
      path: '/accounting/nettings',
      effect: 'Phiếu đảo ghi ngược bút toán, và các khoản hai bên mở lại. Lý do thành diễn giải của phiếu đảo.',
    });
  }
}
