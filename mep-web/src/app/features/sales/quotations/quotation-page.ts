import { ChangeDetectionStrategy, Component, computed, inject, viewChild } from '@angular/core';
import { RouterLink } from '@angular/router';
import { ApiClient } from '@api/api-client';
import type { QuotationView, QuotationWriteRequest } from '@api/generated';
import { DocumentDesk, DocumentPage } from '@core/approvals';
import { noLine, relatedDocuments, shownLines, printout } from '@core/documents';
import { ErrorPresenter } from '@core/errors';
import { UnsavedChanges } from '@core/forms';
import { vietnamToday } from '@shared/dates';
import {
  MepDate,
  MepDocumentFrame,
  MepDownloadButton,
  MepLifecycleCan,
  MepLineGrid,
  MepRef,
  MepRelatedDocument,
  MepRelatedDocuments,
} from '@ui';
import { SHOWN_PRICED_COLUMNS } from '../common/priced-columns';
import { SalesTotals } from '../common/totals';
import { QuotationForm } from './quotation-form';
import { QuotationStore } from './quotation.store';
import { validityOn } from './validity';

/** Trang của một báo giá. Duyệt xong thì lập đơn bán; mỗi báo giá thành đúng một đơn. */
@Component({
  selector: 'mep-quotation-page',
  imports: [
    MepDate,
    MepDocumentFrame,
    MepDownloadButton,
    MepLineGrid,
    MepRef,
    MepRelatedDocuments,
    QuotationForm,
    RouterLink,
    SalesTotals,
  ],
  providers: [QuotationStore, DocumentDesk, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-document-frame
      noun="Báo giá"
      listLink="/sales/quotations"
      [store]="store"
      [desk]="desk"
      [can]="can()"
      [editing]="editing()"
      (edit)="startEditing()"
    >
      <ng-container actions>
        @if (canOrder()) {
          <a class="mep-button" routerLink="/sales/orders/new" [queryParams]="{ quotationId: id() }">Lập đơn bán</a>
        }
        <mep-download-button
          label="Tải bản in"
          fallbackName="ban-in.pdf"
          [load]="print"
          (failed)="presenter.present($event)"
        />
      </ng-container>
      @if (store.doc(); as quotation) {
        @if (editing()) {
          <mep-quotation-form
            [quotation]="quotation"
            [busy]="store.saving()"
            [error]="store.error()"
            (submitted)="save($event)"
            (cancelled)="stopEditing()"
          />
        } @else {
          @if (expired()) {
            <p class="mep-note" data-testid="quotation-expired">
              Báo giá chỉ có hiệu lực đến <mep-date [value]="quotation.validUntil" />. Chỉ lập được đơn bán có ngày
              trong thời hạn đó; khách mua sau ngày này thì lập báo giá mới.
            </p>
          }
          <dl class="mep-facts">
            <div>
              <dt>Khách hàng</dt>
              <dd><mep-ref kind="CUSTOMER" [id]="quotation.customerId" /></dd>
            </div>
            <div>
              <dt>Đơn vị</dt>
              <dd><mep-ref kind="ORG_UNIT" [id]="quotation.orgUnitId" /></dd>
            </div>
            <div>
              <dt>Ngày báo giá</dt>
              <dd><mep-date [value]="quotation.docDate" /></dd>
            </div>
            <div>
              <dt>Có hiệu lực đến</dt>
              <dd>
                @if (quotation.validUntil !== null) {
                  <mep-date [value]="quotation.validUntil" />
                } @else {
                  Không giới hạn
                }
              </dd>
            </div>
            <div>
              <dt>Diễn giải</dt>
              <dd>{{ quotation.description }}</dd>
            </div>
          </dl>
          <h2>Hàng báo giá</h2>
          <mep-line-grid
            label="Hàng báo giá"
            [lines]="lines()"
            [columns]="columns"
            [createLine]="noLine"
            [readonly]="true"
          />
          <mep-sales-totals [of]="quotation" />
          <mep-related-documents [documents]="related()" />
        }
      }
    </mep-document-frame>
  `,
})
export class QuotationPage extends DocumentPage<QuotationView, QuotationWriteRequest> {
  protected readonly store = inject(QuotationStore);
  protected readonly form = viewChild(QuotationForm);

  protected readonly presenter = inject(ErrorPresenter);
  private readonly client = inject(ApiClient);
  protected readonly print = () => printout(this.client, 'quotation', this.id());

  protected readonly columns = SHOWN_PRICED_COLUMNS;
  protected readonly noLine = noLine;
  protected readonly lines = computed(() => shownLines(this.store.doc()?.lines ?? []));
  protected readonly can = computed<MepLifecycleCan>(() => {
    const create = this.session.can('sales.quote:create');
    return { ...this.approvalCan(), edit: create, submit: create, delete: create };
  });
  /** Đã duyệt mà chưa thành đơn. */
  private readonly open = computed(() => {
    const quotation = this.store.doc();
    return quotation?.status === 'APPROVED' && quotation.salesOrderId === null;
  });
  protected readonly canOrder = computed(() => this.open() && this.session.can('sales.order:create'));
  protected readonly expired = computed(() => {
    const quotation = this.store.doc();
    return this.open() && quotation !== null && validityOn(quotation, vietnamToday()) === 'EXPIRED';
  });
  protected readonly related = computed<readonly MepRelatedDocument[]>(() => {
    const orderId = this.store.doc()?.salesOrderId ?? null;
    return orderId === null ? [] : relatedDocuments('SALES_ORDER', [orderId], this.session.can('sales.order:read'));
  });

  constructor() {
    super();
    this.openDesk({
      type: 'QUOTATION',
      noun: 'báo giá',
      list: '/sales/quotations',
      history: (id) => this.store.history(id),
    });
  }
}
