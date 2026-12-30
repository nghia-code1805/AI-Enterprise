import { ChangeDetectionStrategy, Component, computed, inject, viewChild } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { RequisitionView, RequisitionWriteRequest, RfqSummaryView } from '@api/generated';
import { DocumentDesk, DocumentPage } from '@core/approvals';
import { UnsavedChanges } from '@core/forms';
import { relatedData } from '@core/state';
import {
  MepDate,
  MepDocumentFrame,
  MepDocumentLink,
  MepLifecycleCan,
  MepLineColumn,
  MepLineGrid,
  MepRef,
  MepTag,
} from '@ui';
import { of } from 'rxjs';
import { SHOWN_ITEM_COLUMNS } from '../common/columns';
import { noLine, shownLines } from '../common/lines';
import { RFQ_STATUS } from '../common/names';
import { RequisitionForm } from './requisition-form';
import { RequisitionStore } from './requisition.store';

const LINES: readonly MepLineColumn[] = [
  ...SHOWN_ITEM_COLUMNS,
  { field: 'needDate', header: 'Cần trước ngày', kind: 'date' },
  { field: 'note', header: 'Ghi chú', kind: 'text', maxLength: 500 },
];

/** Trang của một đề nghị mua. Duyệt xong thì lập đơn mua ngay hoặc hỏi giá trước; mỗi đề nghị thành đúng một đơn. */
@Component({
  selector: 'mep-requisition-page',
  imports: [MepDate, MepDocumentFrame, MepDocumentLink, MepLineGrid, MepRef, MepTag, RequisitionForm, RouterLink],
  providers: [RequisitionStore, DocumentDesk, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-document-frame
      noun="Đề nghị mua"
      listLink="/purchasing/requisitions"
      [store]="store"
      [desk]="desk"
      [can]="can()"
      [editing]="editing()"
      (edit)="startEditing()"
    >
      <ng-container actions>
        @if (canOrder()) {
          <a class="mep-button" routerLink="/purchasing/orders/new" [queryParams]="{ requisitionId: id() }"
            >Lập đơn mua</a
          >
        }
        @if (canAsk()) {
          <a
            class="mep-button mep-button-secondary"
            routerLink="/purchasing/rfqs/new"
            [queryParams]="{ requisitionId: id() }"
            >Hỏi giá</a
          >
        }
      </ng-container>
      @if (store.doc(); as requisition) {
        @if (requisition.purchaseOrderId; as orderId) {
          <p class="mep-note" data-testid="requisition-order">
            Đề nghị đã thành
            <mep-document-link type="PURCHASE_ORDER" [id]="orderId" [canOpen]="session.can('purchasing.order:read')" />.
          </p>
        }
        @if (editing()) {
          <mep-requisition-form
            [requisition]="requisition"
            [busy]="store.saving()"
            [error]="store.error()"
            (submitted)="save($event)"
            (cancelled)="stopEditing()"
          />
        } @else {
          <dl class="mep-facts">
            <div>
              <dt>Bộ phận cần hàng</dt>
              <dd><mep-ref kind="ORG_UNIT" [id]="requisition.orgUnitId" /></dd>
            </div>
            <div>
              <dt>Ngày đề nghị</dt>
              <dd><mep-date [value]="requisition.docDate" /></dd>
            </div>
            <div>
              <dt>Mua để làm gì</dt>
              <dd>{{ requisition.description }}</dd>
            </div>
          </dl>
          <h2>Hàng cần mua</h2>
          <mep-line-grid
            label="Hàng cần mua"
            [lines]="lines()"
            [columns]="columns"
            [createLine]="noLine"
            [readonly]="true"
          />
          @if (rfqs.failed()) {
            <p class="mep-note" role="alert">
              Chưa tải được các lần hỏi giá.
              <button type="button" class="mep-link-button" (click)="rfqs.reload()">Thử lại</button>
            </p>
          }
          @if (rfqs.data().length > 0) {
            <h2>Các lần hỏi giá</h2>
            <ul class="mep-row-list" data-testid="requisition-rfqs">
              @for (rfq of rfqs.data(); track rfq.id) {
                <li>
                  <a [routerLink]="['/purchasing/rfqs', rfq.id]">{{ rfq.code }}</a>
                  <mep-tag [label]="rfqStatus[rfq.status].label" [tone]="rfqStatus[rfq.status].tone" />
                </li>
              }
            </ul>
          }
        }
      }
    </mep-document-frame>
  `,
})
export class RequisitionPage extends DocumentPage<RequisitionView, RequisitionWriteRequest> {
  protected readonly store = inject(RequisitionStore);
  protected readonly form = viewChild(RequisitionForm);

  protected readonly rfqStatus = RFQ_STATUS;
  protected readonly columns = LINES;
  protected readonly noLine = noLine;
  protected readonly lines = computed(() => shownLines(this.store.doc()?.lines ?? []));
  protected readonly can = computed<MepLifecycleCan>(() => {
    const create = this.session.can('purchasing.requisition:create');
    return { ...this.approvalCan(), edit: create, submit: create, delete: create };
  });
  /** Đã duyệt mà chưa thành đơn. */
  private readonly open = computed(() => {
    const requisition = this.store.doc();
    return requisition?.status === 'APPROVED' && requisition.purchaseOrderId === null;
  });
  protected readonly canOrder = computed(() => this.open() && this.session.can('purchasing.order:create'));
  protected readonly canAsk = computed(() => this.open() && this.session.can('purchasing.rfq:create'));
  protected readonly rfqs = relatedData<RequisitionView, readonly RfqSummaryView[]>(
    this.store.doc,
    ['pur.rfq'],
    [],
    ({ id, status }) =>
      status === 'APPROVED' && this.session.can('purchasing.rfq:read') ? this.store.rfqs(id) : of([]),
  );

  constructor() {
    super();
    this.openDesk({
      type: 'REQUISITION',
      noun: 'đề nghị mua',
      list: '/purchasing/requisitions',
      history: (id) => this.store.history(id),
    });
  }
}
