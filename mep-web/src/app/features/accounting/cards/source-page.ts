import { ChangeDetectionStrategy, Component, computed, inject, viewChild } from '@angular/core';
import { RouterLink } from '@angular/router';
import { askReversal, DocumentDesk, DocumentPage } from '@core/approvals';
import { UnsavedChanges } from '@core/forms';
import { MepDate, MepDocumentFrame, MepDocumentLink, MepLifecycleCan, MepMoney, MepProblemNote, MepRef } from '@ui';
import { CARD, SourceContent, SourceDocument } from './card';
import { SourceStore } from './card.store';
import { SourceForm } from './source-form';

/** Trang của một chứng từ ghi tăng tài sản, hoặc ghi nhận chi phí chờ phân bổ. */
@Component({
  selector: 'mep-source-page',
  imports: [MepDate, MepDocumentFrame, MepDocumentLink, MepMoney, MepProblemNote, MepRef, RouterLink, SourceForm],
  providers: [SourceStore, DocumentDesk, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-document-frame
      [noun]="source.noun"
      [listLink]="source.path"
      [listLabel]="source.label"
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
      @if (store.doc(); as doc) {
        @if (editing()) {
          <mep-source-form
            [document]="doc"
            [busy]="store.saving()"
            [error]="store.error()"
            (submitted)="save($event)"
            (cancelled)="stopEditing()"
          />
        } @else {
          <mep-problem-note [error]="store.error()" />
          <dl class="mep-facts">
            <div>
              <dt>{{ meta.names.total }}, chưa thuế</dt>
              <dd><mep-money [value]="doc.amount" /></dd>
            </div>
            <div>
              <dt>Thuế GTGT</dt>
              <dd><mep-money [value]="doc.vatAmount" /></dd>
            </div>
            <div>
              <dt>Nhà cung cấp</dt>
              <dd><mep-ref kind="SUPPLIER" [id]="doc.supplierId" /></dd>
            </div>
            <div>
              <dt>Hóa đơn</dt>
              <dd>
                {{ doc.invoiceNo ?? '—' }}
                @if (doc.invoiceDate !== null) {
                  ngày <mep-date [value]="doc.invoiceDate" />
                }
              </dd>
            </div>
            <div>
              <dt>Ngày chứng từ</dt>
              <dd><mep-date [value]="doc.docDate" /></dd>
            </div>
            <div>
              <dt>Đơn vị</dt>
              <dd><mep-ref kind="ORG_UNIT" [id]="doc.orgUnitId" /></dd>
            </div>
            @if (doc.reversalOfId !== null) {
              <div>
                <dt>Đảo của</dt>
                <dd><mep-document-link [type]="source.type" [id]="doc.reversalOfId" /></dd>
              </div>
            }
            @if (doc.reversedById !== null) {
              <div>
                <dt>Phiếu đảo</dt>
                <dd><mep-document-link [type]="source.type" [id]="doc.reversedById" /></dd>
              </div>
            }
            <div>
              <dt>Diễn giải</dt>
              <dd>{{ doc.description }}</dd>
            </div>
          </dl>
          <h2>Thẻ</h2>
          <dl class="mep-facts">
            <div>
              <dt>Mã, tên</dt>
              <dd>
                @if (canSeeCard()) {
                  <a [routerLink]="meta.path" [queryParams]="{ q: doc.code }">{{ doc.code }} · {{ doc.name }}</a>
                } @else {
                  {{ doc.code }} · {{ doc.name }}
                }
              </dd>
            </div>
            <div>
              <dt>{{ meta.names.unit }}</dt>
              <dd><mep-ref kind="ORG_UNIT" [id]="doc.cardOrgUnitId" /></dd>
            </div>
            <div>
              <dt>{{ meta.names.months }}</dt>
              <dd>{{ doc.months }}</dd>
            </div>
            <div>
              <dt>{{ meta.names.start }}</dt>
              <dd><mep-date [value]="doc.start" /></dd>
            </div>
            <div>
              <dt>{{ meta.names.account }}</dt>
              <dd>{{ doc.account }}</dd>
            </div>
            @if (doc.accumulatedAccount !== null) {
              <div>
                <dt>Tài khoản hao mòn</dt>
                <dd>{{ doc.accumulatedAccount }}</dd>
              </div>
            }
            <div>
              <dt>{{ meta.names.expenseAccount }}</dt>
              <dd>{{ doc.expenseAccount }}</dd>
            </div>
            @if (doc.vatAccount !== null) {
              <div>
                <dt>Tài khoản thuế GTGT</dt>
                <dd>{{ doc.vatAccount }}</dd>
              </div>
            }
          </dl>
        }
      }
    </mep-document-frame>
  `,
})
export class SourcePage extends DocumentPage<SourceDocument, SourceContent, 'reverse'> {
  protected readonly meta = inject(CARD);
  protected readonly source = this.meta.source;
  protected readonly store = inject(SourceStore);
  protected readonly form = viewChild(SourceForm);

  private readonly canWrite = computed(() => this.session.can(`${this.source.permission}:create`));
  protected readonly can = computed<MepLifecycleCan>(() => ({
    ...this.approvalCan(),
    edit: this.canWrite() && this.store.doc()?.reversalOfId === null,
    submit: this.canWrite(),
    delete: this.canWrite(),
  }));
  protected readonly canReverse = computed(() => {
    const doc = this.store.doc();
    return this.canWrite() && doc?.status === 'POSTED' && doc.reversalOfId === null && doc.reversedById === null;
  });
  /** Thẻ chỉ có sau khi ghi sổ. */
  protected readonly canSeeCard = computed(
    () => this.store.doc()?.status === 'POSTED' && this.session.can(this.meta.tabs[0]?.permission ?? ''),
  );

  constructor() {
    super();
    this.openDesk({
      type: this.source.type,
      noun: this.source.noun.toLowerCase(),
      list: this.source.path,
      history: (id) => this.store.history(id),
      approveQuestion: () => ({
        message:
          this.store.doc()?.reversalOfId === null
            ? this.source.approveMessage
            : 'Duyệt xong thì ghi ngược bút toán của chứng từ gốc và thẻ của nó bị hủy.',
      }),
    });
  }

  protected reverse(): void {
    askReversal({
      notifier: this.notifier,
      router: this.router,
      store: this.store,
      ready: () => this.desk.ready(),
      noun: this.source.noun.toLowerCase(),
      path: this.source.path,
      effect:
        'Phiếu đảo ghi ngược bút toán và hủy thẻ. Không đảo được khi thẻ đã tính chi phí tháng nào, đã ghi giảm, hoặc hóa đơn đã trả tiền.',
    });
  }
}
