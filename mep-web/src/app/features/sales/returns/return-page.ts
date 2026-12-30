import { ChangeDetectionStrategy, Component, computed, inject, viewChild } from '@angular/core';
import { RouterLink } from '@angular/router';
import { ApiClient } from '@api/api-client';
import type { SalesReturnCreateRequest, SalesReturnView } from '@api/generated';
import { DocumentDesk, DocumentPage } from '@core/approvals';
import { noLine, relatedDocuments, shownLines, stockMovesOf } from '@core/documents';
import { ErrorPresenter } from '@core/errors';
import { UnsavedChanges } from '@core/forms';
import { relatedData } from '@core/state';
import { compare } from '@shared/decimal/decimal';
import {
  MepDate,
  MepDocumentFrame,
  MepDocumentLink,
  MepLifecycleCan,
  MepLineColumn,
  MepLineGrid,
  MepRef,
  MepRelatedDocument,
  MepRelatedDocuments,
} from '@ui';
import { of } from 'rxjs';
import { CANCEL_QUESTION, EInvoiceActions, EInvoiceNote, issueState, reissueQuestion } from '../common/einvoice';
import { RETURN_KIND } from '../common/names';
import { SalesTotals } from '../common/totals';
import { ReturnForm } from './return-form';
import { ReturnSource, returnSource, ReturnStore } from './return.store';

const ITEM: MepLineColumn = { field: 'itemId', header: 'Mặt hàng', kind: 'ref', refKind: 'ITEM' };
const QUANTITY: MepLineColumn = { field: 'quantity', header: 'Số trả', kind: 'decimal', decimal: 'quantity' };
const RECEIVED: MepLineColumn = {
  field: 'receivedQuantity',
  header: 'Đã về kho',
  kind: 'progress',
  progress: (line) => ({ done: line['receivedQuantity'] as string, total: line['quantity'] as string }),
};
const AMOUNTS: readonly MepLineColumn[] = [
  { field: 'amount', header: 'Tiền, chưa thuế', kind: 'decimal', decimal: 'money' },
  { field: 'vatRate', header: 'Thuế %', kind: 'decimal', decimal: 'percent' },
  { field: 'vatAmount', header: 'Tiền thuế', kind: 'decimal', decimal: 'money' },
];

/** Trang của một chứng từ hàng trả lại, giảm giá: xem, sửa bản nháp, duyệt, theo dõi hóa đơn điều chỉnh, nhập hàng về kho. */
@Component({
  selector: 'mep-return-page',
  imports: [
    EInvoiceActions,
    EInvoiceNote,
    MepDate,
    MepDocumentFrame,
    MepDocumentLink,
    MepLineGrid,
    MepRef,
    MepRelatedDocuments,
    ReturnForm,
    RouterLink,
    SalesTotals,
  ],
  providers: [ReturnStore, DocumentDesk, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-document-frame
      noun="Hàng trả lại, giảm giá"
      listLink="/sales/returns"
      [store]="store"
      [desk]="desk"
      [can]="can()"
      [editing]="editing()"
      (edit)="startEditing()"
    >
      <ng-container actions>
        <mep-einvoice-actions
          [state]="issue()"
          [canManage]="canManage()"
          [ready]="desk.ready()"
          [xml]="xml"
          (reissue)="reissue()"
          (cancelIssue)="cancelIssue()"
          (failed)="presenter.present($event)"
        />
        @if (canReceive()) {
          <a class="mep-button" routerLink="/inventory/moves/new" [queryParams]="moveParams()">Lập phiếu nhập kho</a>
        }
      </ng-container>
      @if (store.doc(); as salesReturn) {
        @if (editing()) {
          @if (source.data(); as loaded) {
            <mep-return-form
              [source]="loaded"
              [salesReturn]="salesReturn"
              [busy]="store.saving()"
              [error]="store.error()"
              (submitted)="save($event)"
              (cancelled)="stopEditing()"
            />
          }
        } @else {
          <mep-einvoice-note noun="hóa đơn điều chỉnh" [of]="salesReturn" />
          <dl class="mep-facts">
            <div>
              <dt>Khách hàng</dt>
              <dd><mep-ref kind="CUSTOMER" [id]="salesReturn.customerId" /></dd>
            </div>
            <div>
              <dt>Loại</dt>
              <dd>{{ kinds[salesReturn.kind] }}</dd>
            </div>
            <div>
              <dt>Hóa đơn gốc</dt>
              <dd>
                @if (canOpenInvoice()) {
                  <mep-document-link type="SALES_INVOICE" [id]="salesReturn.invoiceId" />
                } @else {
                  <mep-ref kind="DOCUMENT" [id]="salesReturn.invoiceId" show="code" />
                }
              </dd>
            </div>
            <div>
              <dt>Ngày chứng từ</dt>
              <dd><mep-date [value]="salesReturn.docDate" /></dd>
            </div>
            <div>
              <dt>Đơn vị</dt>
              <dd><mep-ref kind="ORG_UNIT" [id]="salesReturn.orgUnitId" /></dd>
            </div>
            @if (salesReturn.warehouseId !== null) {
              <div>
                <dt>Kho nhận hàng về</dt>
                <dd><mep-ref kind="WAREHOUSE" [id]="salesReturn.warehouseId" /></dd>
              </div>
            }
            <div>
              <dt>Lý do</dt>
              <dd>{{ salesReturn.reason }}</dd>
            </div>
          </dl>
          <h2>{{ salesReturn.kind === 'RETURN' ? 'Hàng trả lại' : 'Hàng được giảm giá' }}</h2>
          <mep-line-grid
            label="Hàng của chứng từ"
            [lines]="lines()"
            [columns]="columns()"
            [createLine]="noLine"
            [readonly]="true"
          />
          <mep-sales-totals [of]="salesReturn" />
          @if (source.failed() || moves.failed()) {
            <p class="mep-note" role="alert">
              Chưa tải được hóa đơn gốc và chứng từ liên quan.
              <button type="button" class="mep-link-button" (click)="reloadRelated()">Thử lại</button>
            </p>
          }
          <mep-related-documents [documents]="related()" />
        }
      }
    </mep-document-frame>
  `,
})
export class ReturnPage extends DocumentPage<SalesReturnView, SalesReturnCreateRequest, 'reissue' | 'cancel'> {
  protected readonly store = inject(ReturnStore);
  protected readonly form = viewChild(ReturnForm);
  protected readonly presenter = inject(ErrorPresenter);
  private readonly api = inject(ApiClient);

  protected readonly noLine = noLine;
  protected readonly kinds = RETURN_KIND;
  protected readonly xml = () => this.store.xml(this.id());

  protected readonly canOpenInvoice = computed(() => this.session.can('sales.invoice:read'));
  protected readonly canManage = computed(() => this.session.can('sales.return:approve'));
  private readonly canCreate = computed(() => this.session.can('sales.return:create'));
  /** Hóa đơn gốc và phần còn trả được: chỉ cần khi sửa bản nháp. */
  protected readonly source = relatedData<SalesReturnView, ReturnSource | null>(
    this.store.doc,
    [],
    null,
    ({ status, invoiceId }) =>
      status === 'DRAFT' && this.canCreate() && this.canOpenInvoice() ? returnSource(this.api, invoiceId) : of(null),
  );
  protected readonly can = computed<MepLifecycleCan>(() => {
    const create = this.canCreate();
    return { ...this.approvalCan(), edit: create && this.source.data() !== null, submit: create, delete: create };
  });
  protected readonly issue = computed(() => {
    const salesReturn = this.store.doc();
    return salesReturn === null ? null : issueState(salesReturn, salesReturn.cancellation !== null);
  });

  private readonly approved = computed(() => {
    const status = this.store.doc()?.status;
    return status === 'APPROVED' || status === 'POSTED';
  });
  protected readonly canReceive = computed(() => {
    const salesReturn = this.store.doc();
    return (
      this.approved() &&
      salesReturn?.kind === 'RETURN' &&
      salesReturn.cancellation === null &&
      salesReturn.lines.some((line) => compare(line.quantity ?? '0', line.receivedQuantity ?? '0') > 0) &&
      this.session.can('inventory.stock-move:create')
    );
  });
  protected readonly columns = computed(() => [
    ITEM,
    ...(this.store.doc()?.kind === 'RETURN' ? [QUANTITY, ...(this.approved() ? [RECEIVED] : [])] : []),
    ...AMOUNTS,
  ]);
  protected readonly lines = computed(() =>
    shownLines(
      (this.store.doc()?.lines ?? []).map((line) => ({ ...line, receivedQuantity: line.receivedQuantity ?? '0' })),
    ),
  );
  protected readonly moves = relatedData<SalesReturnView, readonly MepRelatedDocument[]>(
    this.store.doc,
    ['inv.stock_move'],
    [],
    ({ id }) =>
      this.approved() && this.session.can('inventory.stock-move:read') ? stockMovesOf(this.api, id) : of([]),
  );
  /** Hóa đơn gốc rồi các phiếu nhập hàng về. */
  protected readonly related = computed(() => {
    const salesReturn = this.store.doc();
    return salesReturn === null
      ? []
      : [...relatedDocuments('SALES_INVOICE', [salesReturn.invoiceId], this.canOpenInvoice()), ...this.moves.data()];
  });

  constructor() {
    super();
    this.openDesk({
      type: 'SALES_RETURN',
      noun: 'chứng từ trả lại, giảm giá',
      list: '/sales/returns',
      history: (id) => this.store.history(id),
      approveQuestion: () => ({
        message:
          'Duyệt đủ cấp là gửi phát hành hóa đơn điều chỉnh ngay, phát hành xong thì ghi giảm nợ phải thu của khách. Đã phát hành thì không sửa, xóa được.',
      }),
    });
  }

  protected moveParams(): Record<string, string> {
    return { sourceDocType: 'SALES_RETURN', sourceDocId: this.id(), moveType: 'SALES_RETURN' };
  }

  protected reissue(): void {
    this.desk.run('reissue', reissueQuestion(this.issue()), 'Đã gửi lại, đang chờ kết quả');
  }

  protected cancelIssue(): void {
    this.desk.run(
      'cancel',
      {
        ...CANCEL_QUESTION,
        title: 'Hủy chứng từ trả lại, giảm giá?',
        message:
          'Chứng từ giữ số nhưng hết tác dụng, không lấy lại được. Hàng đã nhập về kho thì phải đảo phiếu nhập trước.',
      },
      'Đã hủy chứng từ trả lại, giảm giá',
    );
  }

  protected reloadRelated(): void {
    this.source.reload();
    this.moves.reload();
  }
}
